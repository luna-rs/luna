package io.luna.game.model.mob.combat.attack;

import api.combat.npc.NpcCombatHandler;
import api.combat.npc.dsl.NpcCombatReceiver;
import api.combat.player.PlayerCombatHandler;
import api.combat.player.dsl.PlayerDefenceCombatFilter;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.combat.CombatStance;
import io.luna.game.model.mob.combat.damage.CombatDamage;
import io.luna.game.model.mob.combat.damage.CombatDamageFixtures;
import io.luna.game.model.mob.combat.damage.CombatDamageType;
import kotlin.Unit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Checks when an attack awards its combat experience: at launch, capped to the recipient's health, unless the
 * recipient's defence hooks may change the hit on arrival, and never a second time when the hit is delivered.
 *
 * @author cbartram
 */
class LaunchExperienceTest {

    /**
     * NPC ids far above the 377 range, so no registered combat hook can match them.
     */
    private static final int HOOKED_NPC = 65_001, PLAIN_HOOKED_NPC = 65_002, ORDINARY_NPC = 65_003;

    /**
     * A player attack that records the hits it awards experience for.
     */
    private static final class RecordingAttack extends CombatAttack<Player> {
        final List<CombatDamage> awarded = new ArrayList<>();
        private final boolean awards;
        /** The hit {@link #calculateDamage(Mob)} rolls, and the prepared hit {@link #attack()} found. */
        CombatDamage rolled, attacked;

        RecordingAttack(Player attacker, Mob victim, boolean awards) {
            super(attacker, victim, null, 4);
            this.awards = awards;
        }

        @Override
        public void attack() {
            attacked = nextDamage;
        }

        @Override
        public CombatDamage calculateDamage(Mob other) {
            return rolled;
        }

        @Override
        protected boolean awardsDamageExperience() {
            return awards;
        }

        @Override
        public void awardDamageExperience(CombatDamage damage) {
            awarded.add(damage);
        }
    }

    @BeforeAll
    static void bindings() {
        api.bot.script.InventoryProductionFixtures.INSTANCE.initialize();
    }

    @Test
    void applyAwardsThePrimaryHitBeforeTheAttackRuns() {
        Player player = mock(Player.class, RETURNS_DEEP_STUBS);
        Npc npc = mock(Npc.class, RETURNS_DEEP_STUBS);
        when(npc.isAlive()).thenReturn(true);
        when(npc.getHealth()).thenReturn(10);
        when(npc.getId()).thenReturn(ORDINARY_NPC);
        RecordingAttack attack = new RecordingAttack(player, npc, true);
        attack.rolled = CombatDamageFixtures.hit(player, npc, CombatDamageType.MELEE, 4);

        attack.apply();

        assertEquals(1, attack.awarded.size(), "the primary hit is awarded when the attack commits");
        assertEquals(4, attack.awarded.get(0).getRawAmount());
        assertTrue(attack.attacked.hasLaunchExperience(), "the attack delivers the marked hit");
        assertSame(attack.attacked, attack.getNextDamage());

        attack.apply();
        assertEquals(2, attack.awarded.size());
        assertEquals(4, attack.awarded.get(1).getRawAmount(), "a new launch starts with the recipient's full health");
    }

    @Test
    void awardsOnceAtLaunchCappedToTheRecipientsHealth() {
        Player player = mock(Player.class);
        Npc npc = npc(ORDINARY_NPC, 5);
        RecordingAttack attack = new RecordingAttack(player, npc, true);
        CombatDamage rolled = CombatDamageFixtures.hit(player, npc, CombatDamageType.MELEE, 7);

        CombatDamage launched = attack.awardLaunchExperience(rolled);

        assertTrue(launched.hasLaunchExperience());
        assertEquals(7, launched.getRawAmount(), "the delivered hit keeps its rolled amount");
        assertEquals(1, attack.awarded.size());
        assertEquals(5, attack.awarded.get(0).getRawAmount(), "experience is capped to the health at launch");
        assertSame(launched, attack.awardLaunchExperience(launched), "a marked hit is not awarded again");
        assertEquals(1, attack.awarded.size());
        assertNull(attack.awardLaunchExperience(null));
    }

    @Test
    void laterHitsOfOneLaunchShareTheRecipientsHealth() {
        Player player = mock(Player.class);
        Npc npc = npc(ORDINARY_NPC, 5);
        Npc other = npc(ORDINARY_NPC, 5);
        RecordingAttack attack = new RecordingAttack(player, npc, true);
        // a dragon dagger's two strikes, then a third hit, on a target with five hitpoints left
        for (int strike = 0; strike < 3; strike++) {
            attack.awardLaunchExperience(CombatDamageFixtures.hit(player, npc, CombatDamageType.MELEE, 4));
        }
        attack.awardLaunchExperience(CombatDamageFixtures.hit(player, other, CombatDamageType.MELEE, 4));
        assertEquals(List.of(4, 1, 0, 4), attack.awarded.stream().map(CombatDamage::getRawAmount).toList(),
                "experience for one launch never exceeds each recipient's health");
    }

    @Test
    void noLaunchExperienceForADeadRecipientOrAnAttackWithoutExperience() {
        Player player = mock(Player.class);
        Npc dead = npc(ORDINARY_NPC, 0);
        when(dead.isAlive()).thenReturn(false);
        RecordingAttack attack = new RecordingAttack(player, dead, true);
        CombatDamage rolled = CombatDamageFixtures.hit(player, dead, CombatDamageType.MELEE, 3);
        assertSame(rolled, attack.awardLaunchExperience(rolled));
        assertTrue(attack.awarded.isEmpty());

        Npc npc = npc(ORDINARY_NPC, 10);
        RecordingAttack silent = new RecordingAttack(player, npc, false);
        CombatDamage hit = CombatDamageFixtures.hit(player, npc, CombatDamageType.MELEE, 3);
        assertSame(hit, silent.awardLaunchExperience(hit), "NPC and custom attacks award nothing at launch");
        assertTrue(silent.awarded.isEmpty());
    }

    @Test
    void anNpcDefenceHookDefersTheExperienceToDelivery() {
        NpcCombatReceiver hooked = new NpcCombatReceiver();
        hooked.defend(receiver -> Unit.INSTANCE);
        NpcCombatReceiver plain = new NpcCombatReceiver();
        plain.setDamageExperienceMultiplier(0.5);
        NpcCombatHandler.INSTANCE.getIdMap().put(HOOKED_NPC, hooked);
        NpcCombatHandler.INSTANCE.getIdMap().put(PLAIN_HOOKED_NPC, plain);
        try {
            Player player = mock(Player.class);
            Npc immune = npc(HOOKED_NPC, 10);
            RecordingAttack attack = new RecordingAttack(player, immune, true);
            CombatDamage rolled = CombatDamageFixtures.hit(player, immune, CombatDamageType.MELEE, 4);
            CombatDamage launched = attack.awardLaunchExperience(rolled);
            assertSame(rolled, launched);
            assertFalse(launched.hasLaunchExperience());
            assertTrue(attack.awarded.isEmpty(), "a hit a defend hook may block gives no experience at launch");

            Npc ordinary = npc(PLAIN_HOOKED_NPC, 10);
            RecordingAttack other = new RecordingAttack(player, ordinary, true);
            CombatDamage hit = CombatDamageFixtures.hit(player, ordinary, CombatDamageType.MELEE, 4);
            assertTrue(other.awardLaunchExperience(hit).hasLaunchExperience(),
                    "a combat registration without a defend hook still awards at launch");
            assertEquals(1, other.awarded.size());
        } finally {
            NpcCombatHandler.INSTANCE.getIdMap().remove(HOOKED_NPC);
            NpcCombatHandler.INSTANCE.getIdMap().remove(PLAIN_HOOKED_NPC);
        }
    }

    @Test
    void aMatchingPlayerDefenceHookDefersTheExperienceToDelivery() {
        Player attacker = mock(Player.class);
        Player defender = mock(Player.class, RETURNS_DEEP_STUBS);
        when(defender.isAlive()).thenReturn(true);
        when(defender.getHealth()).thenReturn(20);
        boolean[] blocking = {true};
        ArrayList<PlayerDefenceCombatFilter> listeners = PlayerCombatHandler.INSTANCE.getDefenceListeners();
        PlayerDefenceCombatFilter guard = new PlayerDefenceCombatFilter(listeners,
                receiver -> blocking[0] && receiver.getOther() == attacker && receiver.getSource() != null);
        listeners.add(guard);
        try {
            RecordingAttack attack = new RecordingAttack(attacker, defender, true);
            CombatDamage rolled = CombatDamageFixtures.hit(attacker, defender, CombatDamageType.RANGED, 6);
            assertFalse(attack.awardLaunchExperience(rolled).hasLaunchExperience());
            assertTrue(attack.awarded.isEmpty(), "a hit a player defence hook takes over waits for delivery");

            blocking[0] = false;
            assertTrue(attack.awardLaunchExperience(rolled).hasLaunchExperience());
            assertEquals(6, attack.awarded.get(0).getRawAmount());
        } finally {
            listeners.remove(guard);
        }
    }

    @Test
    void meleeAwardsAtLaunchAndNotAgainOnDelivery() {
        Player player = mock(Player.class, RETURNS_DEEP_STUBS);
        Skill attackSkill = mock(Skill.class);
        Skill hitpoints = mock(Skill.class);
        when(player.skill(Skill.ATTACK)).thenReturn(attackSkill);
        when(player.skill(Skill.STRENGTH)).thenReturn(mock(Skill.class));
        when(player.skill(Skill.DEFENCE)).thenReturn(mock(Skill.class));
        when(player.skill(Skill.HITPOINTS)).thenReturn(hitpoints);
        when(player.getCombat().getStance()).thenReturn(CombatStance.ACCURATE);
        when(player.getEquipment().computeIdForIndex(io.luna.game.model.item.Equipment.WEAPON)).thenReturn(-1);
        Npc npc = npc(ORDINARY_NPC, 30);
        PlayerMeleeCombatAttack melee = new PlayerMeleeCombatAttack(player, npc, -1, 1, 4);
        CombatDamage rolled = CombatDamageFixtures.hit(player, npc, CombatDamageType.MELEE, 3);
        melee.onAttack(rolled);

        CombatDamage launched = melee.awardLaunchExperience(rolled);
        verify(attackSkill).addExperience(12.0);
        verify(hitpoints).addExperience(3 * 1.33);

        melee.onDamageApplied(launched);
        verify(attackSkill, times(1)).addExperience(anyDouble());
        verify(hitpoints, times(1)).addExperience(anyDouble());

        // a hit not awarded at launch, such as one deferred by a defence hook, is awarded on delivery
        CombatDamage deferred = CombatDamageFixtures.hit(player, npc, CombatDamageType.MELEE, 2);
        melee.onDamageApplied(deferred);
        verify(attackSkill).addExperience(8.0);
        verify(hitpoints).addExperience(2 * 1.33);
    }

    @Test
    void rangedAndMagicAwardADeliveredHitOnlyWhenItWasNotAwardedAtLaunch() {
        Player player = mock(Player.class, RETURNS_DEEP_STUBS);
        Skill ranged = mock(Skill.class);
        Skill magic = mock(Skill.class);
        Skill hitpoints = mock(Skill.class);
        when(player.skill(Skill.RANGED)).thenReturn(ranged);
        when(player.skill(Skill.MAGIC)).thenReturn(magic);
        when(player.skill(Skill.HITPOINTS)).thenReturn(hitpoints);
        Npc npc = npc(ORDINARY_NPC, 30);

        io.luna.game.model.def.CombatStyleDefinition style = mock(io.luna.game.model.def.CombatStyleDefinition.class);
        when(style.getRange()).thenReturn(7);
        when(style.getSpeed()).thenReturn(4);
        PlayerRangedCombatAttack shot = new PlayerRangedCombatAttack(player, npc, style,
                mock(io.luna.game.model.def.AmmoDefinition.class));
        shot.onDamageApplied(shot.awardLaunchExperience(CombatDamageFixtures.hit(player, npc, CombatDamageType.RANGED, 2)));
        verify(ranged, times(1)).addExperience(8.0);
        shot.onDamageApplied(CombatDamageFixtures.hit(player, npc, CombatDamageType.RANGED, 3));
        verify(ranged).addExperience(12.0);
        verify(ranged, times(2)).addExperience(anyDouble());

        PlayerMagicCombatAttack spell = new PlayerMagicCombatAttack(player, npc, null, null, null, null, null, null, 5,
                10);
        spell.onDamageApplied(spell.awardLaunchExperience(CombatDamageFixtures.hit(player, npc, CombatDamageType.MAGIC, 5)));
        verify(magic, times(1)).addExperience(10.0);
        spell.onDamageApplied(CombatDamageFixtures.hit(player, npc, CombatDamageType.MAGIC, 1));
        verify(magic).addExperience(2.0);
        verify(magic, times(2)).addExperience(anyDouble());
        verify(hitpoints, times(4)).addExperience(anyDouble());
    }

    @Test
    void typeRegistrationsAndAssignedDefendHooksDefer() {
        Player player = mock(Player.class);
        Npc npc = npc(ORDINARY_NPC, 10);
        NpcCombatReceiver receiver = new NpcCombatReceiver();
        assertFalse(receiver.getDefendsHits());
        receiver.setDefend(hook -> Unit.INSTANCE);
        assertTrue(receiver.getDefendsHits(), "a defend hook assigned as a property counts too");
        var type = kotlin.jvm.JvmClassMappingKt.getKotlinClass(npc.getClass());
        NpcCombatHandler.INSTANCE.getTypeMap().put(type, receiver);
        try {
            RecordingAttack attack = new RecordingAttack(player, npc, true);
            CombatDamage rolled = CombatDamageFixtures.hit(player, npc, CombatDamageType.MAGIC, 3);
            assertFalse(attack.awardLaunchExperience(rolled).hasLaunchExperience(),
                    "a defend hook registered for the NPC's class defers the experience");
            assertTrue(attack.awarded.isEmpty());
        } finally {
            NpcCombatHandler.INSTANCE.getTypeMap().remove(type);
        }
    }

    private static Npc npc(int id, int health) {
        Npc npc = mock(Npc.class);
        when(npc.isAlive()).thenReturn(true);
        when(npc.getHealth()).thenReturn(health);
        when(npc.getId()).thenReturn(id);
        return npc;
    }
}
