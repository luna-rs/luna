package api.bot.boss

import api.bot.isRealBot
import api.bot.social.BotSocialInteractions
import api.bot.zone.SubZone
import engine.bot.gear.BotGearPurpose
import engine.bot.speech.BotChatHandler
import engine.bot.speech.BotChatMessage
import game.bot.scripts.NpcCombatScript
import game.bot.scripts.combat.CombatBotScript
import com.google.common.collect.ImmutableSetMultimap
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * Selects supplied boss outings and recruits safe listeners through delivered public advertisements. Listeners out
 * of earshot hear the same call through [BossCalls].
 *
 * @author lare96
 */
object BossRecruitment : BotChatHandler {
    private val disciplines = listOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC)

    /**
     * Uses established bank anchors; KBD can gather at either of its nearby town banks.
     */
    fun meetingBank(bot: Bot, target: BossTarget): SubZone = when (target) {
        BossTarget.MOLE -> SubZone.FALADOR_EAST_BANK
        BossTarget.KBD -> listOf(SubZone.EDGEVILLE_MAIN, SubZone.VARROCK_MARKETPLACE)
            .minBy { bot.position.computeLongestDistance(it.inside) }
        BossTarget.CHAOS_ELEMENTAL -> SubZone.EDGEVILLE_MAIN
        BossTarget.KALPHITE_QUEEN -> SubZone.AL_KHARID_BANK
    }

    /**
     * Acquires a local opening before constructing the script that owns its finite recruitment lease.
     */
    fun candidate(bot: Bot, duration: Duration): NpcCombatScript? =
        BossTarget.entries.shuffled().firstNotNullOfOrNull { hostScript(bot, it, duration) }

    /**
     * Builds an outing to [target] that this bot can start now, either fully supplied or able to buy what it lacks.
     * A bot whose levels and gear allow a solo trip goes alone unless [forceGroup] asks it to host a party.
     */
    internal fun hostScript(bot: Bot, target: BossTarget, duration: Duration,
                            forceGroup: Boolean = false): NpcCombatScript? {
        if (!bot.isRealBot() || BossOutings.member(bot) != null || BotSocialInteractions.engaged(bot)) return null
        val styles = disciplines.shuffled()
        val ready = styles.firstOrNull { BossReadiness.ready(bot, target, true, it) }
        if (ready != null) return script(bot, target, ready, duration, group = true)
        if (!BossTripSupplies.mayStart(bot, target)) return null
        val purpose = styles.firstOrNull {
            BossReadiness.levelsReady(bot, target, true, it) && BossReadiness.loadout(bot, target, true, it) != null
        } ?: disciplines.firstOrNull { BossReadiness.levelsReady(bot, target, true, it) } ?: return null
        val group = forceGroup || BossReadiness.loadout(bot, target, false, purpose) == null
        return script(bot, target, purpose, duration, group)
    }

    internal fun script(bot: Bot, target: BossTarget, purpose: BotGearPurpose, duration: Duration,
                        group: Boolean): NpcCombatScript {
        val names = ImmutableSetMultimap.builder<SubZone, String>()
        target.bossNpcNames.forEach { names.put(target.zone, it) }
        return NpcCombatScript(bot, duration, mutableListOf(target.zone), names.build(), purpose,
            BossReadiness.loadout(bot, target, group, purpose)?.spell?.spell, groupBoss = group)
    }

    /**
     * Whether the static levels allow a group outing to [target] in any style. Cheap, so callers check it first.
     */
    internal fun levelsQualify(bot: Bot, target: BossTarget): Boolean =
        disciplines.any { BossReadiness.levelsReady(bot, target, true, it) }

    /**
     * The style a recruit would bring to a group outing. A recruit must own a complete trip, or for the Mole its
     * combat gear and food with travel tools it can afford, because the party waits for it.
     */
    internal fun recruitPurpose(bot: Bot, target: BossTarget): BotGearPurpose? {
        val levelled = disciplines.filter { BossReadiness.levelsReady(bot, target, true, it) }
        if (levelled.isEmpty()) return null
        levelled.firstOrNull { BossReadiness.ready(bot, target, true, it) }?.let { return it }
        if (target != BossTarget.MOLE) return null
        return levelled.firstOrNull { BossReadiness.readyForMoleCombat(bot, true, it) }
            ?.takeIf { BossTripSupplies.canBuyMoleTools(bot) }
    }

    override fun handle(message: BotChatMessage): Boolean {
        val host = message.speaker as? Bot ?: return false
        if (!BossOutingSpeechPool.matchesAdvertisement(host, message.text)) return false
        val membership = BossOutings.member(host) ?: return false
        val session = membership.session
        if (session.host !== host || session.phase != BossOutings.Phase.RECRUITING ||
            !session.bank.area.contains(host.position)) return false
        for (listener in message.hearers) {
            if (session.phase != BossOutings.Phase.RECRUITING || session.openSlots == 0) break
            if (BossOutings.member(listener) != null || listener.preferences.dislikesPlayer(host.username) ||
                listener.scriptStack.current() is CombatBotScript ||
                listener.scriptStack.current()?.allowsCombatResponse == false) continue
            BossCalls.answer(listener, session)
        }
        return false
    }
}
