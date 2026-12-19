package io.luna.net.dashboard;

import engine.bot.dashboard.DashboardMap;
import engine.bot.dashboard.DashboardMapRenderer;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Sends the world map that {@link DashboardMapRenderer} drew ahead of time.
 * <ul>
 *   <li>{@code GET /api/map} answers with the {@link DashboardMap}, which lists no images if none were drawn.</li>
 *   <li>{@code GET /api/map/{file}} answers with one of its images.</li>
 * </ul>
 *
 * @author cbartram
 */
final class MapRoutes {

    private static final Logger logger = LogManager.getLogger();

    /**
     * The names that the renderer gives to images. No other file is sent.
     */
    private static final Pattern IMAGE = Pattern.compile("[a-z]+-[0-3]-[0-9a-f]{8}\\.png");

    private final Path folder;

    /**
     * @param folder The folder with the images, which does not have to exist.
     */
    MapRoutes(Path folder) {
        this.folder = folder;
    }

    /**
     * Adds these routes to the route table.
     */
    void addTo(DashboardRouter router) {
        router.signedIn(HttpMethod.GET, "/api/map", this::map);
        router.signedIn(HttpMethod.GET, "/api/map/{file}", this::image);
    }

    private void map(DashboardExchange exchange) {
        try {
            exchange.json(HttpResponseStatus.OK, Files.readAllBytes(folder.resolve(DashboardMapRenderer.LISTING)));
        } catch (NoSuchFileException e) {
            exchange.json(HttpResponseStatus.OK, new DashboardMap(List.of()));
        } catch (IOException e) {
            unreadable(exchange, e);
        }
    }

    private void image(DashboardExchange exchange) {
        String file = exchange.pathParameter("file");
        if (!IMAGE.matcher(file).matches()) {
            exchange.error(HttpResponseStatus.NOT_FOUND, "Not found.");
            return;
        }
        try {
            exchange.image(Files.readAllBytes(folder.resolve(file)));
        } catch (NoSuchFileException e) {
            exchange.error(HttpResponseStatus.NOT_FOUND, "Not found.");
        } catch (IOException e) {
            unreadable(exchange, e);
        }
    }

    private static void unreadable(DashboardExchange exchange, IOException failure) {
        logger.error("The dashboard's map could not be read.", failure);
        exchange.error(HttpResponseStatus.INTERNAL_SERVER_ERROR, "The map could not be read.");
    }
}
