package io.luna.game.persistence;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;

/**
 * Loads or provisions private 32-byte keys for server-side persistence.
 *
 * @author lare96
 */
final class SecurityKeyFile {

    private static final int KEY_BYTES = 32;

    /**
     * Checks persistent data for values that need a pre-existing key.
     *
     * @author lare96
     */
    @FunctionalInterface
    interface ProtectedData {
        boolean exists() throws IOException;
    }

    /**
     * Reads the key or provisions a managed key if no protected data requires the original.
     */
    static byte[] load(Path path, boolean managed, String purpose, String environmentVariable,
                       ProtectedData protectedData) throws IOException {
        if (managed && Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            if (!protectedData.exists()) {
                createKey(path, purpose, environmentVariable);
            } else if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
                // Another startup may have published the key while the save store was being checked.
                throw new IOException("Saved " + purpose + " data requires the original key. Restore " + path
                        + " or set " + environmentVariable + " to the original 32-byte key file.");
            }
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The " + purpose + " key must be a readable regular file: " + path);
        }
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(KEY_BYTES + 1);
            if (bytes.length != KEY_BYTES) {
                Arrays.fill(bytes, (byte) 0);
                throw new IOException("The " + purpose + " key must contain exactly 32 bytes: " + path);
            }
            return bytes;
        }
    }

    private static void createKey(Path path, String purpose, String environmentVariable) throws IOException {
        Path directory = path.getParent();
        Files.createDirectories(directory);
        boolean posix = Files.getFileStore(directory).supportsFileAttributeView("posix");
        Path temporary = posix ? Files.createTempFile(directory, ".luna-key-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
                : Files.createTempFile(directory, ".luna-key-", ".tmp");
        try {
            if (!posix) {
                restrictKeyAccess(temporary, purpose, environmentVariable);
            }
            byte[] bytes = new byte[KEY_BYTES];
            try {
                new SecureRandom().nextBytes(bytes);
                try (var output = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                    ByteBuffer buffer = ByteBuffer.wrap(bytes);
                    while (buffer.hasRemaining()) {
                        output.write(buffer);
                    }
                    output.force(true);
                }
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
            try {
                // Publish complete contents without replacing a key another process has already installed.
                if (posix) {
                    Files.createLink(path, temporary);
                } else {
                    // The Windows provider renames within the directory without replacing the destination.
                    Files.move(temporary, path);
                }
            } catch (FileAlreadyExistsException ignored) {
                return;
            }
            if (posix) {
                try (var parent = FileChannel.open(directory, StandardOpenOption.READ)) {
                    parent.force(true);
                }
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void restrictKeyAccess(Path path, String purpose, String environmentVariable) throws IOException {
        var acl = Files.getFileAttributeView(path, AclFileAttributeView.class);
        if (acl == null) {
            throw new IOException("The " + purpose + " key directory must support private file permissions. "
                    + "Set " + environmentVariable + " to a protected key file.");
        }
        acl.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(acl.getOwner())
                .setPermissions(AclEntryPermission.values()).build()));
    }
}
