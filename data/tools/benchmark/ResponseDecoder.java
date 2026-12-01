import io.luna.net.codec.IsaacCipher;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Incrementally frames the revision 377 server stream and tracks authoritative self and local NPC movement.
 * Other framed packet payloads are discarded without rendering them. Packet lengths come from the local client.
 *
 * @author lare96
 */
public final class ResponseDecoder {
    private static final int[] DX = {-1, 0, 1, -1, 1, -1, 0, 1};
    private static final int[] DY = {1, 1, 1, 0, 0, -1, -1, -1};
    private final IsaacCipher cipher;
    private int opcode = -1, lengthBytes, expectedLength = -1, accumulatedLength, payloadRead;
    private byte[] payload;
    private int baseX, baseY, x, y, plane, selfIndex = -1;
    private boolean regionKnown, positionKnown;
    private long frames, regionSequence, placementSequence, movementSequence, lastMovementNanos, chatSequence;
    private List<LocalNpc> localNpcs = new ArrayList<>();

    /**
     * Immutable local NPC state decoded from normal updates, with the latest overhead speech.
     *
     * @author lare96
     */
    public record NpcView(int index, int id, int x, int y, String forcedChat, long chatSequence, int interactionTarget) {}

    /**
     * Mutable state in the protocol's ordered local NPC list.
     *
     * @author lare96
     */
    private static final class LocalNpc {
        int index, id, x, y, interactionTarget = -1;
        String chat = "";
        long chatSequence;
        LocalNpc(int index, int id, int x, int y) {
            this.index = index; this.id = id; this.x = x; this.y = y;
        }
    }

    /**
     * Initializes the incoming opcode cipher with the server's login seed offset.
     *
     * @param loginSeed The four unmodified seed values used to send login.
     */
    public ResponseDecoder(int[] loginSeed) {
        if (loginSeed.length != 4) throw new IllegalArgumentException("Expected four login seed values");
        int[] serverSeed = loginSeed.clone();
        for (int index = 0; index < serverSeed.length; index++) serverSeed[index] += 50;
        cipher = new IsaacCipher(serverSeed);
        if (SizeConstants.INCOMING_PACKET_LENGTHS.length < 256) throw new IllegalStateException("Packet table length");
    }

    /**
     * Consumes arbitrary stream fragments while preserving framing and cipher state between calls.
     *
     * @param bytes Newly received server bytes in read mode.
     */
    public void accept(ByteBuffer bytes) {
        while (bytes.hasRemaining()) {
            if (opcode < 0) {
                opcode = ((bytes.get() & 255) - cipher.nextInt()) & 255;
                int declared = SizeConstants.INCOMING_PACKET_LENGTHS[opcode];
                expectedLength = declared >= 0 ? declared : -1;
                lengthBytes = declared < 0 ? -declared : 0;
                accumulatedLength = payloadRead = 0;
                payload = declared >= 0 ? new byte[declared] : null;
            }
            while (lengthBytes > 0 && bytes.hasRemaining()) {
                accumulatedLength = accumulatedLength << 8 | bytes.get() & 255;
                if (--lengthBytes == 0) {
                    expectedLength = accumulatedLength;
                    payload = new byte[expectedLength];
                }
            }
            if (expectedLength < 0) return;
            int available = Math.min(bytes.remaining(), expectedLength - payloadRead);
            bytes.get(payload, payloadRead, available);
            payloadRead += available;
            if (payloadRead != expectedLength) return;
            try {
                decode(opcode, payload);
            } catch (RuntimeException failure) {
                throw new IllegalStateException("Malformed server packet opcode=" + opcode + " length=" + payload.length +
                        " frame=" + frames + ": " + failure.getMessage(), failure);
            }
            frames++;
            opcode = -1;
            expectedLength = -1;
            payload = null;
        }
    }

    private void decode(int opcode, byte[] bytes) {
        if (opcode == 222) {
            if (bytes.length != 4) throw new IllegalStateException("Region size");
            int chunkY = (bytes[0] & 255) << 8 | bytes[1] & 255;
            int chunkX = (bytes[2] - 128 & 255) | (bytes[3] & 255) << 8;
            baseX = (chunkX - 6) * 8;
            baseY = (chunkY - 6) * 8;
            regionKnown = true;
            regionSequence++;
        } else if (opcode == 126) {
            if (bytes.length != 3) throw new IllegalStateException("Assignment size");
            selfIndex = (bytes[1] & 255) | (bytes[2] & 255) << 8;
        } else if (opcode == 90) {
            selfMovement(bytes);
        } else if (opcode == 71) {
            npcs(bytes);
        }
    }

    private void selfMovement(byte[] bytes) {
        Bits bits = new Bits(bytes);
        if (bits.read(1) == 0) return;
        int kind = bits.read(2);
        if (kind == 0) return;
        int oldX = x, oldY = y, oldPlane = plane;
        if (kind == 3) {
            if (!regionKnown) throw new IllegalStateException("Placement before region");
            bits.read(1);
            plane = bits.read(2);
            y = baseY + bits.read(7);
            x = baseX + bits.read(7);
            bits.read(1);
            placementSequence++;
            positionKnown = true;
        } else {
            if (!positionKnown) throw new IllegalStateException("Movement before placement");
            stepSelf(bits.read(3));
            if (kind == 2) stepSelf(bits.read(3));
            bits.read(1);
        }
        if (x != oldX || y != oldY || plane != oldPlane) {
            movementSequence++;
            lastMovementNanos = System.nanoTime();
        }
    }

    private void stepSelf(int direction) {
        x += DX[direction]; y += DY[direction];
    }

    private void npcs(byte[] bytes) {
        Bits bits = new Bits(bytes);
        int count = bits.read(8);
        if (count > localNpcs.size()) throw new IllegalStateException("NPC local count exceeds previous count");
        List<LocalNpc> next = new ArrayList<>(255);
        List<LocalNpc> blocks = new ArrayList<>();
        Map<Integer, LocalNpc> indices = new HashMap<>();
        for (int index = 0; index < count; index++) {
            LocalNpc npc = localNpcs.get(index);
            int changed = bits.read(1);
            if (changed != 0) {
                int kind = bits.read(2);
                if (kind == 3) continue;
                if (kind == 0) blocks.add(npc);
                else {
                    stepNpc(npc, bits.read(3));
                    if (kind == 2) stepNpc(npc, bits.read(3));
                    if (bits.read(1) != 0) blocks.add(npc);
                }
            }
            next.add(npc); indices.put(npc.index, npc);
        }
        while (bits.remaining() > 21) {
            int index = bits.read(14);
            if (index == 16383) break;
            if (!positionKnown) throw new IllegalStateException("NPC spawn before placement");
            boolean updated = bits.read(1) != 0;
            int dy = signedFive(bits.read(5)), dx = signedFive(bits.read(5));
            bits.read(1);
            int id = bits.read(13);
            LocalNpc npc = new LocalNpc(index, id, x + dx, y + dy);
            if (indices.put(index, npc) != null) throw new IllegalStateException("Duplicate local NPC index");
            next.add(npc);
            if (updated) blocks.add(npc);
            if (next.size() > 255) throw new IllegalStateException("Too many local NPCs");
        }
        Cursor cursor = new Cursor(bytes, bits.bytePosition());
        for (LocalNpc npc : blocks) {
            int mask = cursor.byteValue();
            if ((mask & 1) != 0) npc.id = cursor.byteValue() << 8 | (cursor.byteValue() - 128 & 255);
            if ((mask & 0x40) != 0) {
                npc.interactionTarget = cursor.byteValue() | cursor.byteValue() << 8;
                if (npc.interactionTarget == 65535) npc.interactionTarget = -1;
            }
            if ((mask & 0x80) != 0) cursor.skip(4);
            if ((mask & 4) != 0) cursor.skip(6);
            if ((mask & 0x20) != 0) {
                npc.chat = cursor.string();
                npc.chatSequence = ++chatSequence;
            }
            if ((mask & 8) != 0) cursor.skip(4);
            if ((mask & 2) != 0) cursor.skip(3);
            if ((mask & 0x10) != 0) cursor.skip(4);
        }
        if (cursor.position != bytes.length) throw new IllegalStateException("NPC payload remainder=" + (bytes.length - cursor.position));
        localNpcs = next;
    }

    private static int signedFive(int value) { return value > 15 ? value - 32 : value; }
    private static void stepNpc(LocalNpc npc, int direction) { npc.x += DX[direction]; npc.y += DY[direction]; }

    /**
     * Reads bounded big-endian bit fields from one complete message.
     *
     * @author lare96
     */
    private static final class Bits {
        final byte[] bytes;
        int position;
        Bits(byte[] bytes) { this.bytes = bytes; }
        int remaining() { return bytes.length * 8 - position; }
        int bytePosition() { return (position + 7) >>> 3; }
        int read(int count) {
            if (count < 0 || count > 31 || remaining() < count) throw new IllegalStateException("Bit payload truncated");
            int value = 0;
            for (int bit = 0; bit < count; bit++, position++)
                value = value << 1 | (bytes[position >>> 3] >>> (7 - (position & 7)) & 1);
            return value;
        }
    }

    /**
     * Reads bounded update-mask fields after the movement bitstream.
     *
     * @author lare96
     */
    private static final class Cursor {
        final byte[] bytes;
        int position;
        Cursor(byte[] bytes, int position) { this.bytes = bytes; this.position = position; }
        int byteValue() { if (position >= bytes.length) throw new IllegalStateException("Byte payload truncated"); return bytes[position++] & 255; }
        void skip(int count) { if (position + count > bytes.length) throw new IllegalStateException("Update block truncated"); position += count; }
        String string() {
            int start = position;
            while (byteValue() != 10) { }
            return new String(bytes, start, position - start - 1, StandardCharsets.ISO_8859_1);
        }
    }

    public int x() { return x; }
    public int y() { return y; }
    public int plane() { return plane; }
    public int selfIndex() { return selfIndex; }
    public boolean positionKnown() { return positionKnown; }
    public long movementSequence() { return movementSequence; }
    public long placementSequence() { return placementSequence; }
    public long regionSequence() { return regionSequence; }
    public long frames() { return frames; }
    public long lastMovementNanos() { return lastMovementNanos; }
    public Collection<NpcView> localNpcs() {
        return localNpcs.stream().map(npc -> new NpcView(npc.index, npc.id, npc.x, npc.y, npc.chat, npc.chatSequence,
                npc.interactionTarget)).toList();
    }
}
