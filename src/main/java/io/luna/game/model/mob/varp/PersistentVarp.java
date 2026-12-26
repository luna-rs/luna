package io.luna.game.model.mob.varp;

import com.google.common.collect.ImmutableMap;
import io.luna.game.model.mob.Player;

/**
 * An enum representing an identifier for a {@link Varp} that is persisted by this server. These varps are usually
 * related to some sort of player settings.
 *
 * @author lare96
 */
public enum PersistentVarp {
    DWARF_CANNON(0),
    DWARF_CANNON_REPAIRS(1),
    COAL_TRUCKS(6),
    CLOCK_TOWER(10),
    FISHING_CONTEST(11),
    MERLINS_CRYSTAL(14),
    MERLINS_CRYSTAL_COMPONENTS(15),
    GOBLIN_DIPLOMACY(62),
    RUNE_MYSTERIES(63),
    LOST_TRIBE(465),
    WATERFALL_QUEST(65),
    WATERFALL_GOLRIE_AND_PUZZLE(66),
    WITCHS_POTION(67),
    BIOHAZARD(68),
    BIOHAZARD_ERRANDS(69),
    UNDERGROUND_PASS(161),
    UNDERGROUND_PASS_FLAGS(162),
    MUSIC_UNLOCKS_1(20),
    MUSIC_UNLOCKS_2(21),
    MUSIC_UNLOCKS_3(22),
    MUSIC_UNLOCKS_4(23),
    MUSIC_UNLOCKS_5(24),
    MUSIC_UNLOCKS_6(25),
    TEMPLE_OF_IKOV(26),
    IKOV_ARROW_CHEST(28),
    COOKS_ASSISTANT(29),
    MONKS_FRIEND(30),
    DORICS_QUEST(31),
    ERNEST_THE_CHICKEN(32),
    ERNEST_LEVERS(33),
    ERNEST_FOUNTAIN(34),
    CLOCK_TOWER_COGS(35),
    MUSIC_UNLOCKS_7(298),
    MUSIC_UNLOCKS_8(311),
    MUSIC_UNLOCKS_9(346),
    MUSIC_UNLOCKS_10(414),
    MUSIC_UNLOCKS_11(464),
    MUSIC_UNLOCKS_12(598),
    MUSIC_UNLOCKS_13(662),
    MUSIC_UNLOCKS_14(721),
    PIRATES_TREASURE(71),
    PIRATES_TREASURE_EMPLOYMENT(72),
    PIRATES_TREASURE_RUM(74),
    DRUIDIC_RITUAL(80),
    QUEST_POINTS(101),
    RESTLESS_GHOST(107),
    TREE_GNOME_VILLAGE(111),
    WITHDRAW_AS_NOTE(115),
    SHILO_VILLAGE(116),
    SHILO_VILLAGE_CLUES(117),
    KNIGHTS_SWORD(122),
    BLACK_KNIGHTS_FORTRESS(130),
    LEGENDS_QUEST(139),
    LEGENDS_QUEST_FLAGS(140),
    ROMEO_JULIET(144),
    SHIELD_OF_ARRAV_PHOENIX(145),
    SHIELD_OF_ARRAV_BLACK_ARM(146),
    LOST_CITY(147),
    FAMILY_CREST(148),
    FAMILY_CREST_FLAGS(149),
    GRAND_TREE(150),
    GRAND_TREE_DACONIA_ROOT(151),
    GRAND_TREE_FEMI(152),
    IMP_CATCHER(160),
    PLAGUE_CITY(165),
    BRIGHTNESS_LEVEL(166),
    MUSIC_VOLUME(168),
    EFFECTS_VOLUME(169),
    MOUSE_TYPE(170),
    CHAT_EFFECTS(171),
    AUTO_RETALIATE(172),
    RUNNING(173),
    JUNGLE_POTION(175),
    ZOGRE_FLESH_EATERS(455),
    DRAGON_SLAYER(176),
    DRAGON_SLAYER_SHIP_REPAIRS(177),
    VAMPIRE_SLAYER(178),
    SHEEP_SHEARER(179),
    GERTRUDES_CAT(180),
    GERTRUDES_CAT_CRATE(181),
    DRAGON_SLAYER_NED_HIRED(183),
    DRAGON_SLAYER_ORACLE(184),
    DRAGON_SLAYER_SHIELD(186),
    DRAGON_SLAYER_WORMBRAIN(187),
    HEROES_QUEST(188),
    MURDER_MYSTERY(192),
    MURDER_POISON_PROOF(193),
    MURDER_EVIDENCE(194),
    MURDER_SUSPECT(195),
    DEMON_SLAYER(222),
    WITCHS_HOUSE(226),
    XP_LAMP(261),
    MAGE_ARENA(267),
    SARADOMIN_CASTS(268),
    GUTHIX_CASTS(269),
    ZAMORAK_CASTS(270),
    PRINCE_ALI_RESCUE(273),
    PRINCE_ALI_KEY_STATUS(274),
    SPLIT_PRIVATE_CHAT(287),
    BIG_CHOMPY_BIRD_HUNTING(293),
    CHOMPY_HUNT_DETAILS(294),
    ELEMENTAL_WORKSHOP(299),
    ROVING_ELVES(402),
    PRIEST_IN_PERIL(302),
    PRIEST_IN_PERIL_MONUMENTS(303),
    NATURE_SPIRIT(307),
    NATURE_SPIRIT_OFFERINGS(308),
    SHADES_OF_MORTTON(339),
    MORTTON_FLAGS(340),
    FREMENNIK_TRIALS(347),
    FREMENNIK_TRIALS_BITS(348),
    THRONE_OF_MISCELLANIA(359),
    MISCELLANIA_LAST_UPDATE(360),
    MISCELLANIA_RATING(361),
    MISCELLANIA_TREASURY(362),
    MISCELLANIA_FLAGS(363),
    MONKEY_MADNESS(365),
    MONKEY_MADNESS_FLAGS(371),
    MONKEY_MADNESS_GNOMES(372),
    MONKEY_MADNESS_MONKEYS(373),
    MONKEY_MADNESS_MISC(374),
    HAND_IN_THE_SAND(635),
    HAND_IN_THE_SAND_SCENE(636),
    IN_SEARCH_OF_THE_MYREQUE(387),
    MYREQUE_ROUTE(388),
    MYREQUE_MEMBERS(389),
    CREATURE_OF_FENKENSTRAIN(399),
    FENKENSTRAIN_FLAGS(400),
    ACCEPT_AID(427),
    THE_THING_SHEARED(690),
    FLOUR_BIN(695),
    RECRUITMENT_DRIVE(496),
    RECRUITMENT_LAB(497),
    RECRUITMENT_ROOM(498),
    TEARS_OF_GUTHIX(449),
    BARROWS(452),
    BARROWS_KILLS(453),
    GARDEN_OF_TRANQUILLITY(553),
    PALACE_GARDEN(554),
    HIDE_ROOFS(718),
    CHRISTMAS_CRISIS(724);

    /**
     * All varps within this enum mapped by client value -> PersistentVarp.
     */
    public static final ImmutableMap<Integer, PersistentVarp> ALL;

    static {
        ImmutableMap.Builder<Integer, PersistentVarp> builder = ImmutableMap.builder();
        for (PersistentVarp varp : values()) {
            builder.put(varp.clientId, varp);
        }
        ALL = builder.build();
    }

    /**
     * The client id of this server varp ({@link Varp#getId()}).
     */
    private final int clientId;

    /**
     * Creates a new {@link PersistentVarp}.
     *
     * @param clientId The client id.
     */
    PersistentVarp(int clientId) {
        this.clientId = clientId;
    }

    /**
     * @return The client id of this server varp ({@link Varp#getId()}).
     */
    public int getClientId() {
        return clientId;
    }
}
