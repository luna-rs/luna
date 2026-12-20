package io.luna.game.model.item.shop;

import api.shop.dsl.ShopHandler.PendingShopItem;
import api.bot.action.trading.BotStoreSales;
import com.google.common.base.Preconditions;
import io.luna.game.model.World;
import io.luna.game.model.def.ItemDefinition;
import io.luna.game.model.item.Inventory;
import io.luna.game.model.area.SimpleBoxArea;
import io.luna.game.model.item.Item;
import io.luna.game.model.item.ItemContainer;
import io.luna.game.model.item.ItemContainer.StackPolicy;
import io.luna.game.model.item.ItemTracker;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.bot.Bot;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * A model representing a single in-game shop where {@link Item}s may be bought and sold.
 * <p>
 * A shop is composed of:
 * <ul>
 *     <li>A backing {@link ItemContainer} that holds the current visible stock.</li>
 *     <li>An original stock snapshot ({@code amountMap}) used to determine restock eligibility and pricing.</li>
 *     <li>A {@link RestockPolicy} that controls if/when stock replenishment is triggered.</li>
 *     <li>A {@link BuyPolicy} that controls whether players may sell items to the shop.</li>
 *     <li>A {@link Currency} item id used to pay for purchases and receive proceeds from sales.</li>
 * </ul>
 * <p>
 * Pricing is dynamic and influenced by how overstocked or understocked the shop is relative to its expected stock.
 * The expected stock for a slot is derived from {@code amountMap} when the shop naturally stocks the item, or
 * {@link #GEN_DEFAULT_STOCK} for general-store style items.
 * <p>
 * This implementation also tracks which {@link Player}s are currently viewing the shop so that display updates
 * can be broadcast when stock changes.
 *
 * @author lare96
 * @author natis1
 */
public final class Shop {

    /**
     * Identifies a native NPC interaction that can open this shop.
     *
     * @author lare96
     */
    public record NpcSeller(int id, int option, String dialogueOption, SimpleBoxArea area) {

        /**
         * Checks the current NPC type and its spawn location, allowing the seller to wander.
         */
        public boolean matches(Npc npc) {
            return npc.getId() == id && (area == null || area.contains(npc.getBasePosition()));
        }
    }

    /**
     * The shop's registered NPC entry points.
     */
    private final List<NpcSeller> npcSellers = new ArrayList<>();
    private final List<NpcSeller> npcSellersView = Collections.unmodifiableList(npcSellers);

    /**
     * Registers a native opener for bot discovery without changing the player's click handler.
     */
    public void registerNpcSeller(NpcSeller seller) {
        npcSellers.add(seller);
    }

    /**
     * Returns the currently registered native NPC entry points.
     */
    public List<NpcSeller> getNpcSellers() {
        return npcSellersView;
    }

    /**
     * Optional pricing for a shop's original stock. Buy prices start at {@code buyMultiplier} of the cache value;
     * sell prices start at {@code sellMultiplier} of that value, and both change by {@code changePerItem} for each
     * unit of stock (the buy side scaled by {@code buyMultiplier} as well).
     */
    public record StockPricing(double sellMultiplier, double changePerItem, double buyMultiplier) {
        public StockPricing {
            Preconditions.checkArgument(Double.isFinite(sellMultiplier) && sellMultiplier >= 0 && sellMultiplier <= 1);
            Preconditions.checkArgument(Double.isFinite(changePerItem) && changePerItem > 0 && changePerItem <= 1);
            Preconditions.checkArgument(Double.isFinite(buyMultiplier) && buyMultiplier > 0 &&
                    buyMultiplier >= sellMultiplier);
        }

        /**
         * Pricing whose buy prices start at the cache value.
         */
        public StockPricing(double sellMultiplier, double changePerItem) {
            this(sellMultiplier, changePerItem, 1.0);
        }
    }

    /**
     * Price change per extra unit stocked for uncommon/rare items in specialty shops.
     */
    private static final double SP_RARE_PRICE_CHANGE = 0.02;

    /**
     * Price change per unit stocked delta for common items in specialty shops.
     */
    private static final double SP_COMM_PRICE_CHANGE = 0.001;

    /**
     * Price change per unit stocked delta for items not naturally stocked by a shop (general-store behavior).
     */
    private static final double GEN_PRICE_CHANGE = 0.03;

    /**
     * The expected stock threshold at which an item is treated as "common" and uses the lower price change value.
     */
    private static final int SP_COMM_THRESHOLD = 20;

    /**
     * The expected default stock used for pricing items that are not naturally stocked by a shop.
     */
    private static final int GEN_DEFAULT_STOCK = 10;

    /**
     * The minimum specialty shop buy/sell price multiplier relative to base item value.
     */
    private static final double SP_MIN_PRICE = 0.1;

    /**
     * The minimum general-store buy price multiplier relative to base item value for non-stocked items.
     */
    private static final double GEN_MIN_PRICE = 0.3;

    /**
     * The maximum price multiplier relative to base item value.
     */
    private static final double MAX_PRICE = 1.3;

    /**
     * The starting sell price multiplier for specialty shops when stock matches expected stock.
     */
    private static final double SP_STARTING_SELL_PRICE = 0.55;

    /**
     * The starting sell price multiplier for general-store style items at default stock.
     */
    private static final double GEN_STARTING_SELL_PRICE = 0.10;

    /**
     * Shared number formatter used when displaying price messages to players.
     */
    private static final NumberFormat PRICE_FORMAT = NumberFormat.getInstance(Locale.CANADA);

    /**
     * The world instance used for scheduling restock tasks.
     */
    private final World world;

    /**
     * The display name of the shop.
     */
    private final String name;

    /**
     * The backing container for shop stock.
     */
    private final ItemContainer items = new ItemContainer(40, StackPolicy.ALWAYS, 3900);

    /**
     * Restock behavior configuration for this shop. {@code null} signifies that this shop will not restock items.
     */
    private final RestockPolicy restockPolicy;

    /**
     * Controls whether (and what) players may sell to this shop.
     */
    private final BuyPolicy buyPolicy;

    /**
     * The currency used by this shop for buying and selling.
     */
    private final Currency currency;

    /**
     * The set of players currently viewing this shop interface.
     */
    private final Set<Player> viewing = new HashSet<>();

    /**
     * The set of items IDs currently contained within this shop.
     */
    private final Set<Integer> itemIds = new HashSet<>();

    /**
     * Snapshot of original stock amounts for each shop slot.
     * <p>
     * A present value indicates the item is naturally stocked by this shop and may be restocked according to policy.
     * {@link OptionalInt#empty()} indicates the slot was originally empty and should be treated as non-stocked for
     * restocking behavior.
     */
    private final OptionalInt[] amountMap;

    /**
     * The restock rate of each shop slot in ticks, or {@code -1} to use the {@link #restockPolicy} rate.
     */
    private final int[] restockRates;

    /**
     * The task responsible for replenishing stock over time, depending on the {@link #restockPolicy}.
     */
    private RestockTask restockTask;

    /**
     * The set of slot indexes that have reached the restock threshold and require replenishment.
     */
    private final Set<Integer> restockItems = new HashSet<>();

    /**
     * Shop-specific pricing for original stock, or {@code null} for the existing specialty-shop defaults.
     */
    private final StockPricing stockPricing;

    // The quote is a pure function of these inputs and this shop's immutable pricing policy. A small direct-mapped
    // cache avoids repeating BigDecimal calculations while bots compare a shop with other suppliers.
    private record BuyQuote(int itemId, int baseValue, boolean original, int expected, int amount, long stock,
                            long cost) {
    }

    private final BuyQuote[] buyQuotes = new BuyQuote[128];

    /**
     * Creates a new {@link Shop}.
     *
     * @param world The world instance used for scheduling restock tasks.
     * @param name The shop name displayed to players.
     * @param restockPolicy The restock policy.
     * @param buyPolicy The policy controlling what items may be sold to this shop.
     * @param currency The currency item used for transactions.
     */
    public Shop(World world, String name, RestockPolicy restockPolicy, BuyPolicy buyPolicy,
                Currency currency) {
        this(world, name, restockPolicy, buyPolicy, currency, null);
    }

    /**
     * Creates a shop with optional pricing for its original stock. Other items retain general-store pricing.
     */
    public Shop(World world, String name, RestockPolicy restockPolicy, BuyPolicy buyPolicy,
                Currency currency, StockPricing stockPricing) {
        this.world = world;
        this.name = name;
        this.restockPolicy = restockPolicy;
        this.buyPolicy = buyPolicy;
        this.currency = currency;
        this.stockPricing = stockPricing;

        amountMap = new OptionalInt[40];
        Arrays.fill(amountMap, OptionalInt.empty());
        restockRates = new int[40];
        Arrays.fill(restockRates, -1);

        restockTask = new RestockTask(this);
        items.setListeners(new ShopListener(this),
                ItemTracker.create(
                        item -> itemIds.add(item.getId()),
                        item -> itemIds.remove(item.getId())
                ));
    }

    /**
     * Sends a message to {@code player} describing how much this shop would pay for the inventory item located at
     * {@code index}.
     *
     * @param player The player requesting the sell value.
     * @param index The inventory slot index.
     */
    public void sendSellValue(Player player, int index) {
        Item item = player.getInventory().get(index);
        if (item != null && computeCanSell(item)) {
            int value = quoteSale(item.getId(), 1);
            if (value == 0) {
                player.sendMessage("The shop cannot take that item right now.");
                return;
            }
            String itemName = item.getItemDef().getName();
            String currencyName = currency.computeName(value);

            player.sendMessage(itemName + ": shop will buy for " + PRICE_FORMAT.format(value) + " " + currencyName + ".");
        } else {
            player.sendMessage("You cannot sell that item here.");
        }
    }

    /**
     * Sends a message to {@code player} describing how much it currently costs to buy the shop item located at
     * {@code index}.
     * <p>
     * If the item slot is empty or out of stock, the player is informed the shop has run out.
     *
     * @param player The player requesting the buy value.
     * @param index The shop container slot index.
     */
    public void sendBuyValue(Player player, int index) {
        Item item = items.get(index);
        if (item != null && item.getAmount() > 0) {
            String itemName = item.getItemDef().getName();
            long cost = computeBuyValue(item, index, 1);
            if (cost > Integer.MAX_VALUE) {
                player.sendMessage("This item costs more " + currency.getPluralName() + " than you can carry.");
                return;
            }
            int value = (int) cost;
            String currencyName = currency.computeName(value);

            player.sendMessage(itemName + ": currently costs " + PRICE_FORMAT.format(value) + " " + currencyName + ".");
        } else {
            player.sendMessage("The shop has run out of stock.");
        }
    }

    private boolean generalStore;

    /**
     * Base item IDs stocked loose when sold in noted form.
     */
    private Set<Integer> unnotesStock = Set.of();

    /**
     * Configures which sold notes this shop adds to its loose stock.
     */
    public void setUnnotesStock(Set<Integer> ids) {
        unnotesStock = Set.copyOf(ids);
    }

    /**
     * Whether this shop supports supplemental bot shopping.
     */
    public boolean isGeneralStore() {
        return generalStore;
    }

    /**
     * Marks a general store during shop registration.
     */
    public void setGeneralStore(boolean generalStore) {
        this.generalStore = generalStore;
    }

    /**
     * Attempts to buy an item from this shop.
     *
     * @param player The player buying items.
     * @param index The shop slot index.
     * @param buyAmount The amount requested.
     * @return {@code true} if at least one item was purchased, otherwise {@code false}.
     */
    public boolean buy(Player player, int index, int buyAmount) {
        if (index < 0 || index >= items.capacity()) return false;
        if (!canTradeWith(player)) {
            return false;
        }
        Inventory inventory = player.getInventory();
        Item shopItem = items.get(index);

        if (shopItem == null || shopItem.getAmount() < 1) {
            player.sendMessage("The shop has run out of stock.");
            return false;
        }

        int requested = Math.min(buyAmount, shopItem.getAmount());
        if (requested < 1) {
            return false;
        }

        int funds = inventory.computeNonDynamicAmountForId(currency.getId());
        int affordable = computeBuyValue(shopItem, index, requested) <= funds ? requested :
                largestQuantity(requested - 1, quantity -> computeBuyValue(shopItem, index, quantity) <= funds);
        if (affordable < requested) {
            player.sendMessage("You do not have enough " + currency.getPluralName() + " to buy this item.");
        }
        if (affordable == 0) {
            return false;
        }

        // Paying the full price can release a slot that smaller purchases would leave occupied.
        buyAmount = inventory.stackable(shopItem) ? affordable : Math.min(affordable, inventory.capacity());
        ItemContainer prepared = preparePurchase(inventory, shopItem, index, buyAmount);
        if (prepared == null && inventory.stackable(shopItem)) {
            buyAmount = Math.min(buyAmount - 1, inventory.computeAddableAmount(shopItem));
            if (buyAmount > 0) {
                prepared = preparePurchase(inventory, shopItem, index, buyAmount);
            }
        } else if (prepared == null) {
            while (buyAmount > 1 && prepared == null) {
                buyAmount--;
                prepared = preparePurchase(inventory, shopItem, index, buyAmount);
            }
        }
        if (prepared == null) {
            inventory.onCapacityExceeded();
            return false;
        }

        int totalValue = (int) computeBuyValue(shopItem, index, buyAmount);
        if (!allowsPurchase(player, shopItem.getId(), buyAmount, totalValue, 0L)) {
            return false;
        }
        Item buyItem = shopItem.withAmount(buyAmount);
        ItemContainer stock = items.workingCopy();
        if (amountMap[index].isPresent()) {
            stock.set(index, shopItem.addAmount(-buyAmount));
        } else if (!stock.removeExactly(index, buyItem)) {
            return false;
        }
        inventory.replaceContents(prepared, items, stock);
        recordPurchase(player, buyItem, new Item(currency.getId(), totalValue));
        return true;
    }

    private ItemContainer preparePurchase(Inventory inventory, Item item, int index, int quantity) {
        ItemContainer prepared = inventory.workingCopy();
        int cost = (int) computeBuyValue(item, index, quantity);
        return prepared.removeExactly(new Item(currency.getId(), cost)) && prepared.addExactly(item.withAmount(quantity))
                ? prepared : null;
    }

    private static int largestQuantity(int limit, IntPredicate fits) {
        int lower = 0;
        int upper = limit;
        while (lower < upper) {
            int mid = lower + (upper - lower) / 2 + (upper - lower) % 2;
            if (fits.test(mid)) {
                lower = mid;
            } else {
                upper = mid - 1;
            }
        }
        return lower;
    }

    private void recordPurchase(Player player, Item item, Item paid) {
        if (api.bot.BotTypes.isRealBot(player) && currency == Currency.COINS) {
            if (generalStore) {
                game.bot.scripts.trading.GeneralStoreShoppingScript.queue((Bot) player, this);
            }
            world.getEconomy().addShopPurchase(item, paid);
        }
    }

    /**
     * Attempts to sell an item from a player's inventory into this shop.
     * <p>
     * The sale flow generally performs:
     * <ol>
     *     <li>Validation that the item exists and may be sold under {@link #buyPolicy}.</li>
     *     <li>Clamping the sell amount to the available inventory quantity.</li>
     *     <li>Checking that the shop has capacity to accept the item.</li>
     *     <li>Checking that the resulting currency can fit in the player's inventory.</li>
     *     <li>Removing the sold item and adding currency to the player.</li>
     *     <li>Adding the sold item into the shop container.</li>
     * </ol>
     *
     * @param player The player selling items.
     * @param index The inventory slot index.
     * @param sellAmount The amount requested.
     * @return {@code true} if the sale completed, otherwise {@code false}.
     */
    public boolean sell(Player player, int index, int sellAmount) {
        if (index < 0 || index >= player.getInventory().capacity()) return false;
        if (!canTradeWith(player)) {
            return false;
        }
        Inventory inventory = player.getInventory();
        Item inventoryItem = inventory.get(index);

        if (inventoryItem == null || !computeCanSell(inventoryItem)) {
            player.sendMessage("You cannot sell that item here.");
            return false;
        }

        sellAmount = Math.min(sellAmount, inventory.computeNonDynamicAmountForId(inventoryItem.getId()));
        if (sellAmount < 1) {
            return false;
        }

        Item sellItem = inventoryItem.withAmount(sellAmount);
        Item stockItem = new Item(computeStockId(sellItem.getId()), sellAmount);
        ItemContainer stock = items.workingCopy();
        if (!stock.addExactly(stockItem)) {
            player.sendMessage("This shop is currently full.");
            return false;
        }

        int totalValue = salePayout(stockItem.getId(), sellAmount);
        if (currency == Currency.COINS && player instanceof Bot bot && api.bot.BotTypes.isRealBot(bot) && !bot.isTemporary()
                && !BotStoreSales.acceptsPayout(bot, sellItem.getId(), sellAmount, totalValue)) {
            return false;
        }
        ItemContainer prepared = inventory.workingCopy();
        if (totalValue == 0 || !prepared.removeExactly(index, sellItem) ||
                !prepared.addExactly(new Item(currency.getId(), totalValue))) {
            inventory.onCapacityExceeded();
            return false;
        }
        inventory.replaceContents(prepared, items, stock);
        return true;
    }

    /**
     * Quotes the same item form, stock capacity and payout as a native sale.
     */
    public int quoteSale(int id, int amount) {
        if (amount < 1 || !computeCanSell(id)) return 0;
        int stockId = computeStockId(id);
        return items.hasSpaceFor(new Item(stockId, amount)) ? salePayout(stockId, amount) : 0;
    }

    /**
     * Exchanges notes for loose stock at the difference between the native sale and subsequent purchase prices.
     */
    public boolean unnote(Player player, int notedId, int amount) {
        Inventory inventory = player.getInventory();
        int noteIndex = inventory.computeIndexForId(notedId);
        if (amount <= 0 || noteIndex < 0 || !canTradeWith(player) || !computeCanSell(inventory.get(noteIndex)) ||
                inventory.get(noteIndex).getAmount() < amount || inventory.get(noteIndex).isDynamic()) {
            return false;
        }

        int id = computeStockId(notedId);
        if (id == notedId || !unnotesStock.contains(id)) {
            return false;
        }
        Item load = new Item(id, amount);
        if (!items.hasSpaceFor(load)) {
            return false;
        }
        int stockIndex = items.computeIndexForId(id);
        long stock = stockIndex < 0 ? 0 : items.computeAmountForIndex(stockIndex);
        int proceeds = salePayout(id, amount);
        long cost = computeBuyValue(load, stockIndex, amount, stock + amount);
        if (proceeds == 0 || cost > Integer.MAX_VALUE ||
                !allowsPurchase(player, id, amount, (int) cost, proceeds)) {
            return false;
        }

        ItemContainer prepared = inventory.workingCopy();
        if (!prepared.removeExactly(noteIndex, new Item(notedId, amount))) {
            return false;
        }
        int netCost = (int) cost - proceeds;
        if ((netCost > 0 && !prepared.removeExactly(new Item(currency.getId(), netCost))) ||
                (netCost < 0 && !prepared.addExactly(new Item(currency.getId(), -netCost))) ||
                !prepared.addExactly(load)) {
            return false;
        }

        inventory.replaceContents(prepared);
        recordPurchase(player, load, new Item(currency.getId(), (int) cost));
        return true;
    }

    private int salePayout(int id, int amount) {
        long value = computeWideSellValue(id, amount);
        return value > Integer.MAX_VALUE ? 0 : (int) Math.max(1L, value);
    }

    private boolean allowsPurchase(Player player, int id, int quantity, int cost, long stagedCoins) {
        if (!(player instanceof Bot bot) || !api.bot.BotTypes.isRealBot(bot) || bot.isTemporary()) return true;
        return api.bot.action.trading.BotTradeBuyingPolicy.INSTANCE.allowsEquipmentPurchase(bot, id, quantity) &&
                (currency != Currency.COINS ||
                        api.bot.action.trading.BotCashBudget.INSTANCE.allowsPurchase(bot, id, quantity, cost, stagedCoins));
    }

    private boolean canTradeWith(Player player) {
        if (player.isEventBot()) {
            return false;
        }
        return !(player instanceof Bot bot) || !bot.isBot() || bot.getActionHandler().getShop().canTradeWith(this);
    }

    /**
     * Computes the total currency cost of purchasing {@code amountBought} units of {@code item} from this shop.
     * <p>
     * Pricing is dynamic and depends on current stock relative to expected stock:
     * <ul>
     *     <li>Items naturally stocked by this shop (slot present in {@code amountMap}) use specialty pricing rules.</li>
     *     <li>Items not naturally stocked use general-store style pricing with {@link #GEN_DEFAULT_STOCK} as expected stock.</li>
     * </ul>
     * <p>
     *
     * @param item The shop item.
     * @param index The slot index in the shop container.
     * @param amountBought The quantity being purchased.
     * @return The total purchase cost in units of {@link #currency}.
     * @throws IllegalArgumentException If {@code amountBought} is negative.
     */
    private long computeBuyValue(Item item, int index, int amountBought) {
        Preconditions.checkArgument(amountBought >= 0);
        return computeBuyValue(item, index, amountBought, items.computeAmountForIndex(index));
    }

    private long computeBuyValue(Item item, int index, int amountBought, long amountStocked) {
        if (amountBought == 0) {
            return 0;
        }
        boolean original = isOriginallyStocked(index);
        int expected = original ? amountMap[index].getAsInt() : GEN_DEFAULT_STOCK;
        int id = item.getId();
        int baseValue = item.getItemDef().getValue();
        int hash = io.luna.util.HashUtils.mix32(31 * (31 * id + amountBought) + Long.hashCode(amountStocked));
        int slot = hash & (buyQuotes.length - 1);
        BuyQuote cached = buyQuotes[slot];
        if (cached != null && cached.itemId == id && cached.baseValue == baseValue && cached.original == original &&
                cached.expected == expected && cached.amount == amountBought && cached.stock == amountStocked) {
            return cached.cost;
        }
        BigDecimal step = priceChange(original, expected);
        BigDecimal floor = BigDecimal.valueOf(original ? SP_MIN_PRICE : GEN_MIN_PRICE);
        BigDecimal value = BigDecimal.valueOf(baseValue);
        if (original && stockPricing != null) {
            value = value.multiply(BigDecimal.valueOf(stockPricing.buyMultiplier()));
        }

        // Purchases grow more expensive as stock falls. Sum the same prices from last to first.
        long lastStockDelta = expected - amountStocked + amountBought - 1;
        BigDecimal highest = BigDecimal.ONE.add(step.multiply(BigDecimal.valueOf(lastStockDelta)));
        BigDecimal total = sumMarginalPrices(highest, floor, step, amountBought).multiply(value);
        long cost = total.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE).add(BigDecimal.valueOf(0.5))) >= 0 ?
                Integer.MAX_VALUE + 1L : Math.max(amountBought, total.setScale(0, RoundingMode.HALF_UP).longValueExact());
        buyQuotes[slot] = new BuyQuote(id, baseValue, original, expected, amountBought, amountStocked, cost);
        return cost;
    }

    /**
     * Computes the current cost of buying up to {@code amount} of {@code id}.
     * <p>
     * The returned price uses the same dynamic stock-based pricing used by a real shop purchase. If the item is not
     * currently stocked, an empty value is returned.
     *
     * @param id The item id to price.
     * @param amount The requested amount.
     * @return The current purchase price, or an empty value if the item is unavailable.
     */
    public OptionalInt computeBuyValue(int id, int amount) {
        Preconditions.checkArgument(amount > 0, "Amount must be greater than zero.");

        int index = items.computeIndexForId(id);
        if (index == -1) {
            return OptionalInt.empty();
        }

        Item item = items.get(index);
        if (item == null || item.getAmount() < 1) {
            return OptionalInt.empty();
        }

        // Clamp against current stock so callers can safely request more than the shop currently has.
        int buyAmount = Math.min(amount, item.getAmount());
        long cost = computeBuyValue(item, index, buyAmount);
        return cost > Integer.MAX_VALUE ? OptionalInt.empty() : OptionalInt.of((int) cost);
    }

    /**
     * Computes the total currency received for selling {@code amountSold} units of an item into this shop.
     * <p>
     * The sell value depends on whether the item is naturally stocked by this shop:
     * <ul>
     *     <li>For specialty-stocked items, the starting multiplier is {@link #SP_STARTING_SELL_PRICE}.</li>
     *     <li>For general/non-stock items, the starting multiplier is derived from {@link #GEN_STARTING_SELL_PRICE}.</li>
     * </ul>
     *
     * @param id The item id being sold.
     * @param amountSold The quantity being sold.
     * @return The total sell value in units of {@link #currency}.
     * @throws IllegalArgumentException If {@code amountSold} is negative.
     */
    public int computeSellValue(int id, int amountSold) {
        long value = computeWideSellValue(id, amountSold);
        return value > Integer.MAX_VALUE ? 0 : (int) value;
    }

    private long computeWideSellValue(int id, int amountSold) {
        Preconditions.checkArgument(amountSold >= 0);
        int storeIndex = items.computeIndexForId(id);
        boolean original = isOriginallyStocked(storeIndex);
        int expected = original ? amountMap[storeIndex].getAsInt() : GEN_DEFAULT_STOCK;
        int stocked = storeIndex < 0 ? 0 : items.computeAmountForIndex(storeIndex);

        StockPricing custom = original ? stockPricing : null;
        double start = custom != null ? custom.sellMultiplier() :
                (original ? SP_STARTING_SELL_PRICE : GEN_STARTING_SELL_PRICE);
        BigDecimal floor = BigDecimal.valueOf(SP_MIN_PRICE);
        if (custom != null && custom.buyMultiplier() < 1) {
            floor = floor.multiply(BigDecimal.valueOf(custom.buyMultiplier()));
        }

        BigDecimal step = priceChange(original, expected);
        BigDecimal firstPrice = BigDecimal.valueOf(start).add(step.multiply(BigDecimal.valueOf((long) expected - stocked)));
        int value = ItemDefinition.ALL.retrieve(id).getValue();
        return sumMarginalPrices(firstPrice, floor, step, amountSold).multiply(BigDecimal.valueOf(value)).longValue();
    }

    private BigDecimal priceChange(boolean original, int expected) {
        if (!original) {
            return BigDecimal.valueOf(GEN_PRICE_CHANGE);
        }
        return BigDecimal.valueOf(stockPricing != null ? stockPricing.changePerItem() :
                expected >= SP_COMM_THRESHOLD ? SP_COMM_PRICE_CHANGE : SP_RARE_PRICE_CHANGE);
    }

    private static BigDecimal sumMarginalPrices(BigDecimal firstPrice, BigDecimal floor, BigDecimal step, int amount) {
        BigDecimal ceiling = BigDecimal.valueOf(MAX_PRICE);
        if (amount == 1) {
            return firstPrice.min(ceiling).max(floor);
        }
        long highCount = countAbove(firstPrice, ceiling, step, amount);
        long linearEnd = countAbove(firstPrice, floor, step, amount);
        long linearCount = linearEnd - highCount;
        BigDecimal total = ceiling.multiply(BigDecimal.valueOf(highCount))
                .add(floor.multiply(BigDecimal.valueOf(amount - linearEnd)));
        if (linearCount > 0) {
            // Average the first and last marginal price in the linear band, then multiply by its size.
            BigDecimal endpoints = firstPrice.add(firstPrice)
                    .subtract(step.multiply(BigDecimal.valueOf(highCount + linearEnd - 1)));
            total = total.add(endpoints.multiply(BigDecimal.valueOf(linearCount)).divide(BigDecimal.valueOf(2)));
        }
        return total;
    }

    private static long countAbove(BigDecimal first, BigDecimal bound, BigDecimal step, int limit) {
        BigDecimal distance = first.subtract(bound);
        if (distance.signum() <= 0) {
            return 0;
        }
        return distance.divide(step, 0, RoundingMode.CEILING).min(BigDecimal.valueOf(limit)).longValue();
    }

    /**
     * Determines whether a given {@link Item} can be sold to this shop.
     * <p>
     * Dynamic items are never accepted: each would take a slot of its own beside the shop's stack of that id, and sell
     * prices are worked out from the first slot holding the id.
     *
     * @param item The item being checked.
     * @return {@code true} if the item can be sold to this shop.
     */
    public boolean computeCanSell(Item item) {
        return !item.isDynamic() && computeCanSell(item.getId());
    }

    /**
     * Determines whether a given item id can be sold to this shop.
     * <p>
     * Items may not be sold if they are:
     * <ul>
     *     <li>A currency identifier.</li>
     *     <li>Not tradeable according to {@link ItemDefinition#isTradeable()}.</li>
     *     <li>Disallowed by {@link #buyPolicy}. {@link BuyPolicy#EXISTING} also accepts notes of stocked items.</li>
     * </ul>
     *
     * @param id The item id being checked.
     * @return {@code true} if the item can be sold to this shop.
     */
    public boolean computeCanSell(int id) {
        if (!Currency.IDENTIFIERS.contains(id) && ItemDefinition.ALL.retrieve(id).isTradeable()) {
            switch (buyPolicy) {
                case ALL:
                    return true;
                case NONE:
                    return false;
                case EXISTING:
                    return items.contains(computeStockId(id));
            }
        }
        return false;
    }

    /**
     * Returns the stock ID for a sale, honoring both explicit unnoting rules and specialty-shop stock.
     *
     * @param id The item id being sold.
     * @return The id the shop stocks it under.
     */
    private int computeStockId(int id) {
        if (buyPolicy == BuyPolicy.EXISTING || !unnotesStock.isEmpty()) {
            ItemDefinition definition = ItemDefinition.ALL.retrieve(id);
            if (definition.isNoted()) {
                int baseId = definition.getUnnotedId().getAsInt();
                if (unnotesStock.contains(baseId) || (buyPolicy == BuyPolicy.EXISTING && items.contains(baseId))) {
                    return baseId;
                }
            }
        }
        return id;
    }

    /**
     * Initializes the shop with a list of starting stock items.
     * <p>
     * This loads the given items into the backing {@link ItemContainer}. The {@link ShopListener}
     * will snapshot original amounts (into {@link #amountMap}) when the container is initialized.
     *
     * @param shopItems The initial items for this shop.
     */
    public void init(List<PendingShopItem> shopItems) {
        if (stockPricing != null && stockPricing.buyMultiplier() < 1.0) {
            for (PendingShopItem item : shopItems) {
                // At minimum stock the buy curve must still cover the sell curve; overstock only widens the gap.
                double spread = stockPricing.buyMultiplier() - stockPricing.sellMultiplier() +
                        item.getMaxStockAmount() * stockPricing.changePerItem() * (stockPricing.buyMultiplier() - 1.0);
                Preconditions.checkArgument(spread >= 0, "Discounted shop pricing would allow profitable resale.");
            }
        }
        items.load(new ArrayList<>(shopItems));
        for (PendingShopItem item : shopItems) {
            int current = item.getAmount();
            boolean balancing = restockPolicy != null && restockPolicy.isBalanced() &&
                    current != item.getMaxStockAmount();
            if (current == 0 || balancing) {
                restockItems.add(item.getIndex());
            }
            amountMap[item.getIndex()] = OptionalInt.of(item.getMaxStockAmount());
            restockRates[item.getIndex()] = item.getRestockRate();
        }
        restockItems();
    }

    /**
     * Triggers restocking behavior based on {@link #restockPolicy}.
     * <p>
     * A new restock task is only created if the previous task has been cancelled. If a task is already
     * running, this method performs no action.
     */
    void restockItems() {
        if (restockPolicy != null && !restockItems.isEmpty()) {
            switch (restockTask.getState()) {
                case RUNNING:
                    return;
                case CANCELLED:
                    restockTask = new RestockTask(this);
                    break;
            }
            world.schedule(restockTask);
        }
    }

    /**
     * Computes how many ticks it takes to move the item at {@code index} one unit back toward its original amount.
     *
     * @param index The shop slot index.
     * @return The item's own restock rate if it has one, otherwise the {@link #restockPolicy} rate.
     */
    int computeRestockRate(int index) {
        int rate = restockRates[index];
        return rate > 0 ? rate : restockPolicy.getRate();
    }

    /**
     * Determines if the slot at {@code index} needs balancing under a {@link RestockPolicy#isBalanced() balanced}
     * policy. That's a stocked item above or below its original amount, or any item the shop doesn't normally stock.
     *
     * @param index The shop slot index.
     * @return {@code true} if the slot is out of balance.
     */
    boolean isOutOfBalance(int index) {
        Item item = items.get(index);
        OptionalInt originalAmount = amountMap[index];
        if (originalAmount.isEmpty()) {
            return item != null;
        }
        return item != null && item.getAmount() != originalAmount.getAsInt();
    }

    /**
     * @return The world this shop restocks in.
     */
    World getWorld() {
        return world;
    }

    /**
     * @return The shop display name.
     */
    public String getName() {
        return name;
    }

    /**
     * @return The backing container holding current shop stock.
     */
    public ItemContainer getItems() {
        return items;
    }

    /**
     * Indicates whether a slot belongs to this shop's original catalogue, without exposing its mutable snapshot.
     * Empty original slots contain sold-in stock and are not a source of unlimited restocking purchases.
     *
     * @param index The shop slot to inspect.
     * @return Whether this slot was originally stocked.
     */
    public boolean isOriginallyStocked(int index) {
        return index >= 0 && index < amountMap.length && amountMap[index].isPresent();
    }

    /**
     * Returns the normal stock of an authored shop slot.
     */
    public int originalStock(int index) {
        return isOriginallyStocked(index) ? amountMap[index].getAsInt() : 0;
    }

    /**
     * @return Restock behavior configuration for this shop. {@code null} signifies that this shop will not restock items.
     */
    public RestockPolicy getRestockPolicy() {
        return restockPolicy;
    }

    /**
     * @return The policy controlling what items players may sell to this shop.
     */
    public BuyPolicy getBuyPolicy() {
        return buyPolicy;
    }

    /**
     * @return The currency used by this shop for purchases and sales.
     */
    public Currency getCurrency() {
        return currency;
    }

    /**
     * Retrieves the set of players currently viewing this shop.
     *
     * @return The viewing set.
     */
    public Set<Player> getViewing() {
        return viewing;
    }

    /**
     * Retrieves the original stock snapshot map for shop slots.
     * <p>
     * Package-private to avoid exposing mutable internal state to outside packages.
     *
     * @return The original stock snapshot.
     */
    OptionalInt[] getAmountMap() {
        return amountMap;
    }

    /**
     * Retrieves the set of slot indexes that have reached the restock threshold and require replenishment.
     *
     * @return The restock-needed slot index set.
     */
    public Set<Integer> getRestockItems() {
        return restockItems;
    }

    /**
     * @return The set of items IDs currently contained within this shop.
     */
    public Set<Integer> getItemIds() {
        return Collections.unmodifiableSet(itemIds);
    }
}
