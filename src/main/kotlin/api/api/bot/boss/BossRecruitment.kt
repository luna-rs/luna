package api.bot.boss

import api.bot.isRealBot
import api.bot.script.BotScript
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
import kotlin.time.Duration.Companion.minutes

/**
 * Selects supplied boss outings and recruits safe nearby listeners through delivered public advertisements.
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
        BossTarget.ANTI_SANTA -> SubZone.LUMBRIDGE_BANK_WORK_AREA
    }

    /**
     * Acquires a local opening before constructing the script that owns its finite recruitment lease.
     */
    fun candidate(bot: Bot, duration: Duration): NpcCombatScript? {
        if (!bot.isRealBot() || BossOutings.member(bot) != null || BotSocialInteractions.engaged(bot)) return null
        val targets = BossTarget.entries.shuffled()
        val styles = disciplines.shuffled()
        for (target in targets) {
            val ready = styles.firstOrNull { BossReadiness.ready(bot, target, true, it) }
            if (ready != null) {
                val group = target != BossTarget.ANTI_SANTA || bot.personality.social >= 0.5 ||
                    !BossReadiness.ready(bot, target, false, ready)
                return script(bot, target, ready, duration, group)
            }
            if (!BossTripSupplies.mayStart(bot, target)) continue
            val purpose = styles.firstOrNull {
                BossReadiness.levelsReady(bot, target, true, it) && BossReadiness.loadout(bot, target, true, it) != null
            } ?: listOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC).firstOrNull {
                BossReadiness.levelsReady(bot, target, true, it)
            } ?: continue
            val group = !BossReadiness.levelsReady(bot, target, false, purpose)
            return script(bot, target, purpose, duration, group)
        }
        return null
    }

    private fun script(bot: Bot, target: BossTarget, purpose: BotGearPurpose, duration: Duration,
                       group: Boolean): NpcCombatScript {
        val names = ImmutableSetMultimap.builder<SubZone, String>()
        target.bossNpcNames.forEach { names.put(target.zone, it) }
        return NpcCombatScript(bot, duration, mutableListOf(target.zone), names.build(), purpose,
            BossReadiness.loadout(bot, target, group, purpose)?.spell?.spell, groupBoss = group)
    }

    private fun listenerPurpose(bot: Bot, target: BossTarget): BotGearPurpose? {
        val equipped = disciplines.firstOrNull { BossReadiness.ready(bot, target, true, it) }
        if (equipped != null || target != BossTarget.MOLE) return equipped
        val purpose = disciplines.firstOrNull { BossReadiness.readyForMoleCombat(bot, true, it) } ?: return null
        return purpose.takeIf { BossTripSupplies.canBuyMoleTools(bot) }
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
            if (BossOutings.member(listener) != null || BotSocialInteractions.engaged(listener) ||
                listener.preferences.dislikesPlayer(host.username) ||
                !BotScript.ActionSafety.NON_COMBAT.allows(listener) || listener.overlays.hasWindow() ||
                listener.scriptStack.current() is CombatBotScript ||
                listener.scriptStack.current()?.allowsCombatResponse == false) continue
            val purpose = listenerPurpose(listener, membership.target) ?: continue
            val recruit = BossOutings.joinAdvertised(listener, membership) ?: continue
            val script = script(listener, membership.target, purpose, 90.minutes, group = true)
            script.outingMembership = recruit
            listener.scriptStack.softPushHead(script)
        }
        return false
    }
}
