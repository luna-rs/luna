package io.luna.net.dashboard;

import io.luna.game.cache.Cache;
import io.luna.game.cache.icon.ItemIconRenderer;
import io.luna.game.cache.icon.NpcIconRenderer;
import io.luna.game.cache.icon.SkillIcons;
import io.luna.game.model.mob.combat.state.NpcCombatContext;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sends the icons of items, which {@link ItemIconRenderer} draws from the game cache when somebody asks for them, those
 * of NPCs from {@link NpcIconRenderer}, and the {@link SkillIcons}.
 * <ul>
 *   <li>{@code GET /api/icons} answers with the {@link Listing}, which tells how to ask for an icon.</li>
 *   <li>{@code GET /api/icons/<id>-<version>.png} answers with the icon of an item.</li>
 *   <li>{@code GET /api/icons/npc-<id>-<version>.png} answers with the picture of an NPC.</li>
 *   <li>{@code GET /api/icons/skills-<version>.png} answers with the icons of all skills on one sheet.</li>
 * </ul>
 * Icons are drawn on a thread of their own. Browsers keep them, so those of items and NPCs are not kept here.
 *
 * @author cbartram
 */
final class IconRoutes {

    private static final Logger logger = LogManager.getLogger();

    /**
     * The name of an icon, or of the sheet with the skills. The version is part of it, so browsers can keep it for
     * good.
     */
    private static final Pattern ICON = Pattern.compile("((?:" + Npcs.PREFIX + ")?[0-9]{1,5}|" + Sheet.NAME + ")-([0-9a-f]{8})\\.png");

    /**
     * What a page has to know to ask for icons.
     *
     * @param version The version that belongs in the name of every item's icon.
     * @param stacks By item, the amounts from which a stack has the icon of another item, from the smallest up.
     * @param skills The icons of the skills, or {@code null} if the cache has none that can be read.
     * @param npcs How to ask for the picture of an NPC, or {@code null} if they cannot be read.
     */
    private record Listing(String version, Map<Integer, List<ItemIconRenderer.Stack>> stacks, Sheet skills,
                           Npcs npcs) {
    }

    /**
     * The pictures of NPCs.
     *
     * @param version The version that belongs in the name of every picture.
     * @param bosses The id of each boss by its name.
     */
    private record Npcs(String version, Map<String, Integer> bosses) {

        private static final String PREFIX = "npc-";

        private static Npcs of(NpcIconRenderer npcs) {
            return new Npcs(npcs.version(), npcs.named(NpcCombatContext::isBoss));
        }
    }

    /**
     * The icons of the skills beside each other, by skill id from the left.
     *
     * @param file The name to ask for it by.
     * @param size The pixels along the side of an icon.
     */
    private record Sheet(String file, int size) {

        private static final String NAME = "skills";

        private static Sheet of(SkillIcons skills) {
            return new Sheet(NAME + "-" + skills.version() + ".png", SkillIcons.SIZE);
        }
    }

    /**
     * Where icons come from.
     */
    private record Icons(ItemIconRenderer items, Optional<SkillIcons> skills, Optional<NpcIconRenderer> npcs) {
    }

    /**
     * Something that is drawn or read from the cache.
     */
    @FunctionalInterface
    private interface Work<T> {

        T with(Icons icons) throws IOException;
    }

    /**
     * Reads icons from the cache.
     */
    @FunctionalInterface
    private interface Source<T> {

        T read(Cache cache) throws IOException;
    }

    private final Cache cache;

    private final Executor worker;

    /**
     * Made by the worker for the first request, and only used by it.
     */
    private Icons icons;

    /**
     * @param cache The open game cache.
     * @param worker Runs one task at a time.
     */
    IconRoutes(Cache cache, Executor worker) {
        this.cache = cache;
        this.worker = worker;
    }

    /**
     * Adds these routes to the route table.
     */
    void addTo(DashboardRouter router) {
        router.signedIn(HttpMethod.GET, "/api/icons", this::listing);
        router.signedIn(HttpMethod.GET, "/api/icons/{file}", this::icon);
    }

    private void listing(DashboardExchange exchange) {
        answer(exchange, icons -> new Listing(icons.items.version(), icons.items.stacks(),
                icons.skills.map(Sheet::of).orElse(null), icons.npcs.map(Npcs::of).orElse(null)), listing -> exchange.json(HttpResponseStatus.OK, listing));
    }

    private void icon(DashboardExchange exchange) {
        Matcher file = ICON.matcher(exchange.pathParameter("file"));
        if (!file.matches()) {
            exchange.error(HttpResponseStatus.NOT_FOUND, "Not found.");
            return;
        }
        answer(exchange, icons -> encode(draw(icons, file.group(1), file.group(2))),
                png -> png.ifPresentOrElse(exchange::image,
                        () -> exchange.error(HttpResponseStatus.NOT_FOUND, "Not found.")));
    }

    /**
     * Draws what a file name stands for, or nothing if there is no such icon in that version.
     */
    private static Optional<BufferedImage> draw(Icons icons, String name, String version) throws IOException {
        if (name.equals(Sheet.NAME)) {
            return icons.skills.filter(skills -> version.equals(skills.version())).map(SkillIcons::sheet);
        }
        if (name.startsWith(Npcs.PREFIX)) {
            return icons.npcs.isPresent() && version.equals(icons.npcs.get().version())
                    ? icons.npcs.get().draw(Integer.parseInt(name.substring(Npcs.PREFIX.length()))) : Optional.empty();
        }
        return version.equals(icons.items.version()) ? icons.items.draw(Integer.parseInt(name)) : Optional.empty();
    }

    /**
     * Lets the worker do something and answers with the result.
     */
    private <T> void answer(DashboardExchange exchange, Work<T> work, Consumer<T> show) {
        CompletableFuture.supplyAsync(() -> run(work), worker).whenCompleteAsync((result, failure) -> {
            if (failure == null) {
                show.accept(result);
            } else {
                logger.error("An icon could not be drawn for the dashboard.", failure.getCause());
                exchange.error(HttpResponseStatus.INTERNAL_SERVER_ERROR, "The icon could not be drawn.");
            }
        }, exchange.executor());
    }

    private <T> T run(Work<T> work) {
        try {
            if (icons == null) {
                icons = new Icons(new ItemIconRenderer(cache), read("skills", SkillIcons::new),
                        read("NPCs", NpcIconRenderer::new));
            }
            return work.with(icons);
        } catch (IOException e) {
            throw new CompletionException(e);
        }
    }

    /**
     * Reads icons that those of items do without, since another cache may have other sprites or definitions.
     */
    private <T> Optional<T> read(String what, Source<T> source) {
        try {
            return Optional.of(source.read(cache));
        } catch (IOException | RuntimeException e) {
            logger.error("The icons of the {} could not be read for the dashboard.", what, e);
            return Optional.empty();
        }
    }

    private static Optional<byte[]> encode(Optional<BufferedImage> icon) throws IOException {
        if (icon.isEmpty()) {
            return Optional.empty();
        }
        var png = new ByteArrayOutputStream();
        // Given a plain stream, ImageIO would go through a temporary file.
        try (var output = new MemoryCacheImageOutputStream(png)) {
            ImageIO.write(icon.get(), "png", output);
        }
        return Optional.of(png.toByteArray());
    }
}
