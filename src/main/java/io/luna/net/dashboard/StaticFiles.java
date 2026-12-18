package io.luna.net.dashboard;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reads the dashboard's pages from a folder on the classpath, so they always match the server they were built with.
 *
 * @author cbartram
 */
final class StaticFiles {

    /**
     * The content type by file extension. Files with any other extension are not served.
     */
    private static final Map<String, String> CONTENT_TYPES = Map.of(
            "html", "text/html; charset=utf-8",
            "js", "text/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "json", "application/json",
            "svg", "image/svg+xml",
            "png", "image/png",
            "ico", "image/x-icon");

    /**
     * What a folder or file name may look like. It cannot start with a dot, so {@code ..} never leaves the folder, and
     * it holds no backslash, colon or percent sign.
     */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9._-]*");

    /**
     * A page and what it is.
     */
    record StaticFile(String contentType, byte[] content) {
    }

    private final String folder;

    /**
     * @param folder The folder's absolute name on the classpath, such as {@code /dashboard}.
     */
    StaticFiles(String folder) {
        this.folder = folder;
    }

    /**
     * Reads a file.
     *
     * @param path The decoded request path. {@code /} is {@code index.html}.
     * @return The file, or {@code null} if there is none or the path is not allowed.
     * @throws IOException If the file is there but cannot be read.
     */
    StaticFile read(String path) throws IOException {
        String file = path.equals("/") ? "/index.html" : path;
        if (!file.startsWith("/")) {
            return null;
        }
        for (String name : file.substring(1).split("/", -1)) {
            if (!NAME.matcher(name).matches()) {
                return null;
            }
        }
        String contentType = CONTENT_TYPES.get(file.substring(file.lastIndexOf('.') + 1));
        if (contentType == null) {
            return null;
        }
        try (InputStream content = StaticFiles.class.getResourceAsStream(folder + file)) {
            return content == null ? null : new StaticFile(contentType, content.readAllBytes());
        }
    }
}
