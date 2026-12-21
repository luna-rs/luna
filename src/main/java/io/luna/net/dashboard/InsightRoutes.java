package io.luna.net.dashboard;

import engine.bot.dashboard.BotInsights;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;

import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Answers what the pages beyond the fleet ask for when they are opened, so that the live stream stays small.
 * <ul>
 *   <li>{@code GET /api/population}: every bot of the world with its levels.</li>
 *   <li>{@code GET /api/social}: who knows whom.</li>
 *   <li>{@code GET /api/boss-readiness}: how many bots have the levels for each boss.</li>
 *   <li>{@code GET /api/history}: how the last day went, or the last week with {@code ?hours=168}.</li>
 *   <li>{@code GET /api/bot-health}: what goes wrong with the bots.</li>
 *   <li>{@code GET /api/economy}: prices, trades and wealth, for the same times as the history.</li>
 *   <li>{@code GET /api/economy/items}: every item with its price, for the same times.</li>
 *   <li>{@code GET /api/economy/items/<id>}: the prices and trades of one item, for the same times.</li>
 * </ul>
 *
 * @author cbartram
 */
final class InsightRoutes {

    private final BotInsights insights;

    /**
     * @param insights Where the answers come from.
     */
    InsightRoutes(BotInsights insights) {
        this.insights = insights;
    }

    /**
     * Adds these routes to the route table.
     */
    void addTo(DashboardRouter router) {
        add(router, "/api/population", exchange -> insights.population());
        add(router, "/api/social", exchange -> insights.social());
        add(router, "/api/boss-readiness", exchange -> insights.bossReadiness());
        add(router, "/api/history", exchange -> insights.history(exchange.queryParameter("hours")));
        add(router, "/api/bot-health", exchange -> insights.health());
        add(router, "/api/economy", exchange -> insights.economy(exchange.queryParameter("hours")));
        add(router, "/api/economy/items", exchange -> insights.items(exchange.queryParameter("hours")));
        router.signedIn(HttpMethod.GET, "/api/economy/items/{id}", this::item);
    }

    private void item(DashboardExchange exchange) {
        BotRoutes.answer(exchange, insights.item(exchange.pathParameter("id"), exchange.queryParameter("hours")),
                found -> found.ifPresentOrElse(item -> exchange.json(HttpResponseStatus.OK, item),
                        () -> exchange.error(HttpResponseStatus.NOT_FOUND, "No price of such an item is known.")));
    }

    private static <T> void add(DashboardRouter router, String path,
                                Function<DashboardExchange, CompletableFuture<T>> ask) {
        router.signedIn(HttpMethod.GET, path, exchange ->
                BotRoutes.answer(exchange, ask.apply(exchange), found -> exchange.json(HttpResponseStatus.OK, found)));
    }
}
