package io.luna.net.dashboard;

import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Sends each request to the route for its method and path. Everything outside {@code /api/} is a static file.
 * <p>
 * A route's path may have parameters, such as {@code /api/bots/{username}}. Each stands for one part of the path
 * between slashes, and its value is in {@link DashboardExchange#pathParameter}. A route for the exact path goes first.
 * <p>
 * Add every route before the listener is bound, since connections only read the table.
 *
 * @author cbartram
 */
final class DashboardRouter {

    private static final Logger logger = LogManager.getLogger();

    /**
     * The start of every path that is a route rather than a static file.
     */
    private static final String API = "/api/";

    /**
     * An entry of the route table.
     *
     * @param open Whether it answers without a sign in.
     * @param handler Answers the request, now or later.
     */
    private record Route(boolean open, Consumer<DashboardExchange> handler) {
    }

    /**
     * A parameter in a route's path, with its name as the group.
     */
    private static final Pattern PARAMETER = Pattern.compile("\\{([a-zA-Z]+)}");

    /**
     * The routes without parameters by path, then by method name.
     */
    private final Map<String, Map<String, Route>> routes = new HashMap<>();

    /**
     * The routes with parameters by path, then by method name.
     */
    private final Map<String, ParameterRoutes> parameterRoutes = new LinkedHashMap<>();

    /**
     * The routes of one path with parameters.
     *
     * @param path Matches the paths of requests, with a named group for each parameter.
     * @param methods The routes by method name.
     */
    private record ParameterRoutes(Pattern path, Map<String, Route> methods) {

        private ParameterRoutes(String path) {
            this(Pattern.compile(PARAMETER.matcher(path).replaceAll("(?<$1>[^/]+)")), new TreeMap<>());
        }
    }

    private final DashboardAuth auth;

    private final StaticFiles files;

    /**
     * Creates a router with the routes that sign in and out.
     *
     * @param auth Decides who is signed in.
     * @param files The dashboard's pages.
     */
    DashboardRouter(DashboardAuth auth, StaticFiles files) {
        this.auth = auth;
        this.files = files;
        open(HttpMethod.GET, "/api/health", exchange -> exchange.json(HttpResponseStatus.OK, Map.of("ok", true)));
        open(HttpMethod.GET, "/api/login", auth::methods);
        open(HttpMethod.POST, "/api/login", auth::login);
        open(HttpMethod.POST, "/api/logout", auth::logout);
        signedIn(HttpMethod.GET, "/api/me", auth::me);
    }

    /**
     * Adds a route that answers anybody.
     */
    private void open(HttpMethod method, String path, Consumer<DashboardExchange> handler) {
        add(method, path, new Route(true, handler));
    }

    /**
     * Adds a route that only answers requests that are signed in.
     */
    void signedIn(HttpMethod method, String path, Consumer<DashboardExchange> handler) {
        add(method, path, new Route(false, handler));
    }

    private void add(HttpMethod method, String path, Route route) {
        Map<String, Route> methods = PARAMETER.matcher(path).find()
                ? parameterRoutes.computeIfAbsent(path, ParameterRoutes::new).methods
                : routes.computeIfAbsent(path, key -> new TreeMap<>());
        methods.put(method.name(), route);
    }

    /**
     * Answers a request, or hands it to a route that will.
     */
    void handle(DashboardExchange exchange) {
        if (!exchange.path().startsWith(API)) {
            file(exchange);
            return;
        }
        Map<String, Route> methods = find(exchange);
        if (methods == null) {
            exchange.error(HttpResponseStatus.NOT_FOUND, "Not found.");
            return;
        }
        Route route = methods.get(exchange.method().name());
        if (route == null) {
            wrongMethod(exchange, methods.keySet().stream().collect(Collectors.joining(", ")));
        } else if (route.open || auth.admit(exchange)) {
            route.handler.accept(exchange);
        }
    }

    /**
     * Finds the routes for a request's path and tells the exchange the path's parameters.
     *
     * @return The routes by method name, or {@code null} if there are none.
     */
    private Map<String, Route> find(DashboardExchange exchange) {
        Map<String, Route> exact = routes.get(exchange.path());
        if (exact != null) {
            return exact;
        }
        for (ParameterRoutes candidate : parameterRoutes.values()) {
            Matcher path = candidate.path.matcher(exchange.path());
            if (path.matches()) {
                exchange.pathParameters(path);
                return candidate.methods;
            }
        }
        return null;
    }

    private void file(DashboardExchange exchange) {
        if (!HttpMethod.GET.equals(exchange.method())) {
            wrongMethod(exchange, HttpMethod.GET.name());
            return;
        }
        StaticFiles.StaticFile file;
        try {
            file = files.read(exchange.path());
        } catch (IOException e) {
            logger.error("A dashboard page could not be read.", e);
            exchange.error(HttpResponseStatus.INTERNAL_SERVER_ERROR, "The page could not be read.");
            return;
        }
        if (file == null) {
            exchange.error(HttpResponseStatus.NOT_FOUND, "Not found.");
        } else {
            exchange.file(file.contentType(), file.content());
        }
    }

    private static void wrongMethod(DashboardExchange exchange, String allowed) {
        exchange.answerHeader(HttpHeaderNames.ALLOW, allowed);
        exchange.error(HttpResponseStatus.METHOD_NOT_ALLOWED, "Method not allowed.");
    }
}
