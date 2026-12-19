package io.luna.net.dashboard;

import io.luna.game.cache.Cache;
import io.luna.game.cache.icon.ItemIconRenderer;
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
 * Sends the icons of items, which {@link ItemIconRenderer} draws from the game cache when somebody asks for them.
 * <ul>
 *   <li>{@code GET /api/icons} answers with the {@link Listing}, which tells how to ask for an icon.</li>
 *   <li>{@code GET /api/icons/<id>-<version>.png} answers with the icon of an item.</li>
 * </ul>
 * Icons are drawn on a thread of their own. Browsers keep them, so nothing is kept here.
 *
 * @author cbartram
 */
final class IconRoutes {

    private static final Logger logger = LogManager.getLogger();

    /**
     * The name of an icon. The version is part of it, so browsers can keep an icon for good.
     */
    private static final Pattern ICON = Pattern.compile("([0-9]{1,5})-([0-9a-f]{8})\\.png");

    /**
     * What a page has to know to ask for icons.
     *
     * @param version The version that belongs in the name of every icon.
     * @param stacks By item, the amounts from which a stack has the icon of another item, from the smallest up.
     */
    private record Listing(String version, Map<Integer, List<ItemIconRenderer.Stack>> stacks) {
    }

    /**
     * Something that is drawn or read from the cache.
     */
    @FunctionalInterface
    private interface Work<T> {

        T with(ItemIconRenderer renderer) throws IOException;
    }

    private final Cache cache;

    private final Executor worker;

    /**
     * Made by the worker for the first request, and only used by it.
     */
    private ItemIconRenderer renderer;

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
        answer(exchange, icons -> new Listing(icons.version(), icons.stacks()),
                listing -> exchange.json(HttpResponseStatus.OK, listing));
    }

    private void icon(DashboardExchange exchange) {
        Matcher file = ICON.matcher(exchange.pathParameter("file"));
        if (!file.matches()) {
            exchange.error(HttpResponseStatus.NOT_FOUND, "Not found.");
            return;
        }
        int id = Integer.parseInt(file.group(1));
        String version = file.group(2);
        answer(exchange, icons -> version.equals(icons.version()) ? encode(icons.draw(id)) : Optional.<byte[]>empty(),
                png -> png.ifPresentOrElse(exchange::image,
                        () -> exchange.error(HttpResponseStatus.NOT_FOUND, "Not found.")));
    }

    /**
     * Lets the worker do something and answers with the result.
     */
    private <T> void answer(DashboardExchange exchange, Work<T> work, Consumer<T> show) {
        CompletableFuture.supplyAsync(() -> run(work), worker).whenCompleteAsync((result, failure) -> {
            if (failure == null) {
                show.accept(result);
            } else {
                logger.error("An item icon could not be drawn for the dashboard.", failure.getCause());
                exchange.error(HttpResponseStatus.INTERNAL_SERVER_ERROR, "The icon could not be drawn.");
            }
        }, exchange.executor());
    }

    private <T> T run(Work<T> work) {
        try {
            if (renderer == null) {
                renderer = new ItemIconRenderer(cache);
            }
            return work.with(renderer);
        } catch (IOException e) {
            throw new CompletionException(e);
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
