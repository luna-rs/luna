package io.luna.game.cache.icon;

import io.luna.game.cache.icon.IconRaster.Corner;
import io.luna.game.cache.icon.IconRaster.Paint;
import io.netty.buffer.ByteBuf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * A 3D model of the cache, as far as it takes to draw it on an icon: its points, and the triangles between them.
 *
 * @author cbartram
 */
final class IconModel {

    /**
     * The length of the counts and flags at the end of a model's data.
     */
    private static final int FOOTER_LENGTH = 18;

    /**
     * Where the light of every icon comes from, and the length of that vector.
     */
    private static final int LIGHT_X = -50;
    private static final int LIGHT_Y = -10;
    private static final int LIGHT_Z = -50;
    private static final int LIGHT_LENGTH = 71;

    /**
     * The light on a face without any from that direction, and how strong the light is from there.
     */
    private static final int AMBIENT = 64;
    private static final int CONTRAST = 768;

    /**
     * The longest side a normal may have before its length is calculated, which keeps that within an integer.
     */
    private static final int LONGEST_NORMAL = 8192;

    /**
     * What a number in the client's fixed point angles is multiplied with. A full turn is 2048.
     */
    private static final int ONE = 1 << 16;

    /**
     * How far the eye is from the icon of an item, in pixels.
     */
    private static final int FOCAL_LENGTH = 512;

    /**
     * How many times its own size a model is away that is drawn to fit, and the farthest that keeps within an integer.
     */
    private static final int SIZES_AWAY = 6;
    private static final int FARTHEST = 16_000;

    /**
     * The bits of a face's type: whether one light covers the whole face, and whether it has a texture. The other bits
     * are then the number of its texture's placement.
     */
    private static final int FLAT = 1;
    private static final int TEXTURED = 2;

    /**
     * The first of the two priorities whose faces are drawn between those of the others, by how far away they are.
     */
    private static final int FIRST_FLOATING_PRIORITY = 10;

    /**
     * Where a texture lies on a model.
     *
     * @param origin The point at the texture's top left corner.
     * @param right The point at its right.
     * @param down The point at its bottom.
     */
    private record Placement(int origin, int right, int down) {
    }

    /**
     * How the eye sees the model.
     *
     * @param focalLength How far the eye is from the icon, in pixels.
     * @param centerX The column of the icon that is straight ahead.
     * @param centerY The row that is.
     */
    private record Lens(int focalLength, int centerX, int centerY) {
    }

    /**
     * A face that can be seen, and how far away it is.
     */
    private record SeenFace(int face, int depth) {
    }

    private final int[] x;

    private final int[] y;

    private final int[] z;

    /**
     * The points at the corners of each face.
     */
    private final int[] a;

    private final int[] b;

    private final int[] c;

    private final int[] types;

    private final int[] priorities;

    private final int[] transparencies;

    /**
     * The packed color of each face, or the number of its texture.
     */
    private final int[] colors;

    private final Placement[] placements;

    /**
     * Decodes a model.
     *
     * @param data The unpacked data. It is read from its start to its end.
     */
    IconModel(ByteBuf data) {
        ByteBuf footer = data.slice(data.writerIndex() - FOOTER_LENGTH, FOOTER_LENGTH);
        int points = footer.readUnsignedShort();
        int faces = footer.readUnsignedShort();
        placements = new Placement[footer.readUnsignedByte()];
        boolean hasTypes = footer.readUnsignedByte() == 1;
        int priority = footer.readUnsignedByte();
        boolean hasTransparencies = footer.readUnsignedByte() == 1;
        boolean hasFaceBones = footer.readUnsignedByte() == 1;
        boolean hasPointBones = footer.readUnsignedByte() == 1;
        int xLength = footer.readUnsignedShort();
        int yLength = footer.readUnsignedShort();
        int zLength = footer.readUnsignedShort();
        int cornersLength = footer.readUnsignedShort();

        // The parts follow each other in this order.
        ByteBuf pointFlags = data.readSlice(points);
        ByteBuf cornerKinds = data.readSlice(faces);
        priorities = priority == 255 ? bytes(data, faces) : filled(faces, priority);
        data.skipBytes(hasFaceBones ? faces : 0);
        types = hasTypes ? bytes(data, faces) : new int[faces];
        data.skipBytes(hasPointBones ? points : 0);
        transparencies = hasTransparencies ? bytes(data, faces) : new int[faces];
        ByteBuf corners = data.readSlice(cornersLength);
        colors = new int[faces];
        Arrays.setAll(colors, face -> data.readUnsignedShort());
        Arrays.setAll(placements, placement ->
                new Placement(data.readUnsignedShort(), data.readUnsignedShort(), data.readUnsignedShort()));
        x = coordinates(pointFlags, 1, data.readSlice(xLength));
        y = coordinates(pointFlags, 2, data.readSlice(yLength));
        z = coordinates(pointFlags, 4, data.readSlice(zLength));
        a = new int[faces];
        b = new int[faces];
        c = new int[faces];
        readCorners(cornerKinds, corners);
    }

    /**
     * Puts several models together, such as the body and the weapon of an NPC. They keep their places.
     *
     * @param parts The models, which are not changed.
     */
    IconModel(List<IconModel> parts) {
        x = joined(parts, part -> part.x);
        y = joined(parts, part -> part.y);
        z = joined(parts, part -> part.z);
        priorities = joined(parts, part -> part.priorities);
        transparencies = joined(parts, part -> part.transparencies);
        colors = joined(parts, part -> part.colors);
        placements = parts.stream().flatMap(part -> Arrays.stream(part.placements)).toArray(Placement[]::new);
        a = joined(parts, part -> part.a);
        b = joined(parts, part -> part.b);
        c = joined(parts, part -> part.c);
        types = joined(parts, part -> part.types);
        int points = 0;
        int faces = 0;
        int textures = 0;
        for (IconModel part : parts) {
            for (int face = faces; face < faces + part.a.length; face++) {
                a[face] += points;
                b[face] += points;
                c[face] += points;
                // The bits above the flags of a face with a texture are the number of its placement.
                types[face] += (types[face] & TEXTURED) == 0 ? 0 : textures << 2;
            }
            for (int texture = textures; texture < textures + part.placements.length; texture++) {
                Placement own = placements[texture];
                placements[texture] = new Placement(own.origin + points, own.right + points, own.down + points);
            }
            points += part.x.length;
            faces += part.a.length;
            textures += part.placements.length;
        }
    }

    private static int[] joined(List<IconModel> parts, Function<IconModel, int[]> values) {
        return parts.stream().map(values).flatMapToInt(Arrays::stream).toArray();
    }

    private static int[] bytes(ByteBuf data, int count) {
        return IntStream.range(0, count).map(index -> data.readUnsignedByte()).toArray();
    }

    private static int[] filled(int length, int value) {
        int[] values = new int[length];
        Arrays.fill(values, value);
        return values;
    }

    /**
     * Reads one coordinate of every point. Each is stored as the difference to the last point, if there is any.
     *
     * @param flags A byte for each point.
     * @param flag The bit that tells whether this coordinate differs.
     * @param differences The differences.
     */
    private static int[] coordinates(ByteBuf flags, int flag, ByteBuf differences) {
        int[] values = new int[flags.readableBytes()];
        int last = 0;
        for (int point = 0; point < values.length; point++) {
            if ((flags.getUnsignedByte(point) & flag) != 0) {
                last += readDifference(differences);
            }
            values[point] = last;
        }
        return values;
    }

    /**
     * Reads a number with a sign, which takes one byte from -64 to 63 and otherwise two.
     */
    private static int readDifference(ByteBuf data) {
        return data.getUnsignedByte(data.readerIndex()) < 128 ? data.readUnsignedByte() - 64
                : data.readUnsignedShort() - 49152;
    }

    /**
     * Reads the corners of every face. Most faces share two of them with the last one.
     */
    private void readCorners(ByteBuf kinds, ByteBuf differences) {
        int first = 0;
        int second = 0;
        int third = 0;
        int last = 0;
        for (int face = 0; face < a.length; face++) {
            switch (kinds.readUnsignedByte()) {
                case 1 -> {
                    first = last + readDifference(differences);
                    second = first + readDifference(differences);
                    last = second;
                }
                case 2 -> second = third;
                case 3 -> first = third;
                case 4 -> {
                    int swapped = first;
                    first = second;
                    second = swapped;
                }
                default -> {
                    // The face has no corners of its own and is never seen.
                    continue;
                }
            }
            third = last + readDifference(differences);
            last = third;
            a[face] = first;
            b[face] = second;
            c[face] = third;
        }
    }

    /**
     * Draws the model as an item is seen in the inventory.
     *
     * @param look How the item changes its model and how it is turned.
     * @param zoom How far away the model is.
     * @param colors The colors of the cache.
     * @param textures The textures by their number.
     * @param icon Where to draw it.
     */
    void draw(ItemLook look, int zoom, IconColors colors, IconTexture[] textures, IconRaster icon) {
        resize(look);
        recolor(look);
        Light light = new Light(AMBIENT + look.ambient, (CONTRAST + look.contrast) * LIGHT_LENGTH >> 8);
        View view = new View(look, zoom, new Lens(FOCAL_LENGTH, icon.center(), icon.center()));
        for (int face : view.facesFromTheBack()) {
            view.draw(face, light, colors, textures, icon);
        }
    }

    /**
     * Draws the model as large as the icon allows, wherever its origin is.
     *
     * @param look How the model is changed and turned.
     * @param colors The colors of the cache.
     * @param textures The textures by their number.
     * @param icon Where to draw it.
     * @param margin The pixels to leave free on each side.
     */
    void drawToFit(ItemLook look, IconColors colors, IconTexture[] textures, IconRaster icon, int margin) {
        resize(look);
        recolor(look);
        Light light = new Light(AMBIENT + look.ambient, (CONTRAST + look.contrast) * LIGHT_LENGTH >> 8);
        int reach = Stream.of(x, y, z).flatMapToInt(Arrays::stream).map(Math::abs).max().orElse(1);
        int zoom = Math.clamp((long) reach * SIZES_AWAY, 1, FARTHEST);
        // As far away as the focal length, one unit of the model is about one pixel.
        Lens measure = new Lens(zoom, 0, 0);
        View measured = new View(look, zoom, measure);
        IntSummaryStatistics across = Arrays.stream(measured.iconX).summaryStatistics();
        IntSummaryStatistics down = Arrays.stream(measured.iconY).summaryStatistics();
        double scale = 2.0 * (icon.center() - margin)
                / Math.max(1, Math.max(across.getMax() - across.getMin(), down.getMax() - down.getMin()));
        Lens lens = new Lens((int) (zoom * scale),
                icon.center() - (int) (scale * (across.getMin() + across.getMax()) / 2),
                icon.center() - (int) (scale * (down.getMin() + down.getMax()) / 2));
        View view = new View(look, zoom, lens);
        for (int face : view.facesFromTheBack()) {
            view.draw(face, light, colors, textures, icon);
        }
    }

    private void resize(ItemLook look) {
        for (int point = 0; point < x.length; point++) {
            x[point] = x[point] * look.scaleX / 128;
            y[point] = y[point] * look.scaleY / 128;
            z[point] = z[point] * look.scaleZ / 128;
        }
    }

    private void recolor(ItemLook look) {
        look.colors.forEach(change -> Arrays.setAll(colors, face ->
                colors[face] == change.from() ? change.to() : colors[face]));
    }

    /**
     * The light on the model.
     */
    private final class Light {

        private final int ambient;

        private final int strength;

        /**
         * The sum of the normals of the faces around each point, and how many there are.
         */
        private final int[][] normals = new int[x.length][4];

        /**
         * The light on each flat face.
         */
        private final int[] flat = new int[a.length];

        private Light(int ambient, int strength) {
            this.ambient = ambient;
            this.strength = strength;
            for (int face = 0; face < a.length; face++) {
                int[] normal = normalOf(face);
                if ((types[face] & FLAT) != 0) {
                    flat[face] = ambient + towardsLight(normal) / (strength + strength / 2);
                    continue;
                }
                for (int point : new int[]{a[face], b[face], c[face]}) {
                    for (int part = 0; part < 4; part++) {
                        normals[point][part] += normal[part];
                    }
                }
            }
        }

        /**
         * Finds the direction that a face looks in.
         *
         * @return Its x, y and z with a length of 256 together, and then the number 1 for counting it.
         */
        private int[] normalOf(int face) {
            int rightX = x[b[face]] - x[a[face]];
            int rightY = y[b[face]] - y[a[face]];
            int rightZ = z[b[face]] - z[a[face]];
            int downX = x[c[face]] - x[a[face]];
            int downY = y[c[face]] - y[a[face]];
            int downZ = z[c[face]] - z[a[face]];
            int normalX = rightY * downZ - downY * rightZ;
            int normalY = rightZ * downX - downZ * rightX;
            int normalZ = rightX * downY - downX * rightY;
            while (Math.max(Math.abs(normalX), Math.max(Math.abs(normalY), Math.abs(normalZ))) > LONGEST_NORMAL) {
                normalX >>= 1;
                normalY >>= 1;
                normalZ >>= 1;
            }
            int length = Math.max(1, (int) Math.sqrt(normalX * normalX + normalY * normalY + normalZ * normalZ));
            return new int[]{normalX * 256 / length, normalY * 256 / length, normalZ * 256 / length, 1};
        }

        private static int towardsLight(int[] normal) {
            return LIGHT_X * normal[0] + LIGHT_Y * normal[1] + LIGHT_Z * normal[2];
        }

        /**
         * @param point A corner of the face.
         * @return The packed color of the face there, or with a texture its shade from 0 to 127.
         */
        private int on(int face, int point) {
            int light = flat[face];
            if ((types[face] & FLAT) == 0) {
                int[] normal = normals[point];
                int divisor = strength * normal[3];
                light = divisor == 0 ? ambient : ambient + towardsLight(normal) / divisor;
            }
            if ((types[face] & TEXTURED) != 0) {
                return 127 - Math.clamp(light, 0, 127);
            }
            int lightness = Math.clamp(light * (colors[face] & 0x7f) >> 7, 2, 126);
            return colors[face] & 0xff80 | lightness;
        }
    }

    /**
     * The model as it is seen from the eye.
     */
    private final class View {

        private final int[] viewX = new int[x.length];

        private final int[] viewY = new int[x.length];

        private final int[] viewZ = new int[x.length];

        private final int[] iconX = new int[x.length];

        private final int[] iconY = new int[x.length];

        /**
         * How far away the model's origin is.
         */
        private final int originZ;

        private final Lens lens;

        private View(ItemLook look, int zoom, Lens lens) {
            this.lens = lens;
            int sinPitch = sine(look.rotationX);
            int cosPitch = cosine(look.rotationX);
            int height = Math.max(0, -Arrays.stream(y).min().orElse(0));
            int up = (sinPitch * zoom >> 16) + height / 2 + look.offsetY;
            int away = (cosPitch * zoom >> 16) + look.offsetY;
            originZ = up * sinPitch + away * cosPitch >> 16;
            for (int point = 0; point < x.length; point++) {
                int[] rolled = turn(x[point], y[point], look.rotationZ);
                int[] turned = turn(rolled[0], z[point], look.rotationY);
                int pointY = rolled[1] + up;
                int pointZ = turned[1] + away;
                viewX[point] = turned[0] + look.offsetX;
                viewY[point] = pointY * cosPitch - pointZ * sinPitch >> 16;
                viewZ[point] = pointY * sinPitch + pointZ * cosPitch >> 16;
                // A point beside the eye would be infinitely far to a side.
                int distance = viewZ[point] == 0 ? 1 : viewZ[point];
                iconX[point] = lens.centerX + viewX[point] * lens.focalLength / distance;
                iconY[point] = lens.centerY + viewY[point] * lens.focalLength / distance;
            }
        }

        /**
         * Turns a point around an axis, given its two coordinates across that axis.
         */
        private static int[] turn(int across, int along, int angle) {
            if (angle == 0) {
                return new int[]{across, along};
            }
            int sine = sine(angle);
            int cosine = cosine(angle);
            return new int[]{along * sine + across * cosine >> 16, along * cosine - across * sine >> 16};
        }

        private static int sine(int angle) {
            return (int) (ONE * Math.sin(angle * 0.0030679615));
        }

        private static int cosine(int angle) {
            return (int) (ONE * Math.cos(angle * 0.0030679615));
        }

        /**
         * Finds the faces that can be seen, in the order to draw them.
         * <p>
         * Faces with a higher priority are drawn over the others wherever they are. Those with the last two priorities
         * go behind some of the others if they are further away than these are on average.
         */
        private List<Integer> facesFromTheBack() {
            List<SeenFace> seen = IntStream.range(0, a.length).filter(this::isTowardsTheEye)
                    .mapToObj(face -> new SeenFace(face, depthOf(face)))
                    .sorted(Comparator.comparingInt(SeenFace::depth).reversed()).toList();
            List<SeenFace> floating = new ArrayList<>();
            for (int priority = FIRST_FLOATING_PRIORITY; priority < FIRST_FLOATING_PRIORITY + 2; priority++) {
                floating.addAll(withPriority(seen, priority));
            }
            List<Integer> order = new ArrayList<>(seen.size());
            int drawn = 0;
            for (int priority = 0; priority < FIRST_FLOATING_PRIORITY; priority++) {
                int depth = switch (priority) {
                    case 0 -> averageDepth(seen, 1, 2);
                    case 3 -> averageDepth(seen, 3, 4);
                    case 5 -> averageDepth(seen, 6, 8);
                    default -> Integer.MAX_VALUE;
                };
                while (drawn < floating.size() && floating.get(drawn).depth > depth) {
                    order.add(floating.get(drawn++).face);
                }
                withPriority(seen, priority).forEach(face -> order.add(face.face));
            }
            floating.subList(drawn, floating.size()).forEach(face -> order.add(face.face));
            return order;
        }

        private int depthOf(int face) {
            return (viewZ[a[face]] + viewZ[b[face]] + viewZ[c[face]] - 3 * originZ) / 3;
        }

        private boolean isTowardsTheEye(int face) {
            int firstX = iconX[a[face]] - iconX[b[face]];
            int firstY = iconY[a[face]] - iconY[b[face]];
            int secondX = iconX[c[face]] - iconX[b[face]];
            int secondY = iconY[c[face]] - iconY[b[face]];
            return firstX * secondY - firstY * secondX > 0;
        }

        private List<SeenFace> withPriority(List<SeenFace> seen, int priority) {
            return seen.stream().filter(face -> priorities[face.face] == priority).toList();
        }

        /**
         * @return The average depth of the faces with one of two priorities, or the lowest number if there are none.
         */
        private int averageDepth(List<SeenFace> seen, int priority, int other) {
            return (int) Math.floor(seen.stream()
                    .filter(face -> priorities[face.face] == priority || priorities[face.face] == other)
                    .mapToInt(SeenFace::depth).average().orElse(Integer.MIN_VALUE));
        }

        private void draw(int face, Light light, IconColors palette, IconTexture[] textures, IconRaster icon) {
            Corner first = corner(face, a[face], light);
            Corner second = corner(face, b[face], light);
            Corner third = corner(face, c[face], light);
            Paint paint = (types[face] & TEXTURED) == 0 ? (column, row, color) -> palette.rgb(color >> 8)
                    : textured(textures[colors[face]], placements[types[face] >> 2]);
            icon.draw(first, second, third, transparencies[face], paint);
        }

        private Corner corner(int face, int point, Light light) {
            return new Corner(iconX[point], iconY[point], light.on(face, point));
        }

        /**
         * Stretches a texture over a face. Every pixel of the icon is a line from the eye, and this finds where on the
         * texture it meets the plane that the texture lies on.
         */
        private Paint textured(IconTexture texture, Placement placement) {
            double[] origin = pointOf(placement.origin);
            double[] right = minus(pointOf(placement.right), origin);
            double[] down = minus(pointOf(placement.down), origin);
            double[] acrossRight = cross(down, origin);
            double[] acrossDown = cross(origin, right);
            double[] plane = cross(right, down);
            return (column, row, shade) -> {
                double[] line = {column - lens.centerX, row - lens.centerY, lens.focalLength};
                double distance = dot(plane, line);
                int textureX = (int) (dot(acrossRight, line) / distance * IconTexture.SIZE);
                int textureY = (int) (dot(acrossDown, line) / distance * IconTexture.SIZE);
                return texture.shaded(Math.clamp(textureX, 0, IconTexture.SIZE - 1), textureY, shade >> 8);
            };
        }

        private double[] pointOf(int point) {
            return new double[]{viewX[point], viewY[point], viewZ[point]};
        }

        private static double[] minus(double[] point, double[] other) {
            return new double[]{point[0] - other[0], point[1] - other[1], point[2] - other[2]};
        }

        private static double[] cross(double[] one, double[] other) {
            return new double[]{one[1] * other[2] - one[2] * other[1], one[2] * other[0] - one[0] * other[2],
                    one[0] * other[1] - one[1] * other[0]};
        }

        private static double dot(double[] one, double[] other) {
            return one[0] * other[0] + one[1] * other[1] + one[2] * other[2];
        }
    }
}
