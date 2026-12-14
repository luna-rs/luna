package io.luna.game.model.mob.combat.damage;

import io.luna.game.model.EntityState;
import io.luna.game.model.mob.MobReferenceFixtures;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.combat.attack.CombatAttack;
import io.luna.game.model.mob.combat.state.NpcCombatContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Checks that the mark of a hit whose experience was awarded at launch survives every copy made on its way to
 * delivery, so the attack's damage callback can tell it apart.
 *
 * @author cbartram
 */
class LaunchExperienceMarkTest {

    @Test
    void markingCopiesTheHitOnce() {
        Player attacker = mock(Player.class);
        Npc victim = mock(Npc.class);
        CombatDamage rolled = new CombatDamage(attacker, victim, CombatDamageType.MELEE, OptionalInt.of(7), true);
        assertFalse(rolled.hasLaunchExperience());

        CombatDamage marked = rolled.withLaunchExperience();
        assertNotSame(rolled, marked);
        assertTrue(marked.hasLaunchExperience());
        assertFalse(rolled.hasLaunchExperience(), "the rolled hit itself is unchanged");
        assertSame(attacker, marked.getAttacker());
        assertSame(victim, marked.getVictim());
        assertEquals(CombatDamageType.MELEE, marked.getType());
        assertEquals(7, marked.getRawAmount());
        assertTrue(marked.isAccurate());
        assertSame(marked, marked.withLaunchExperience(), "a marked hit is not copied again");
    }

    @Test
    void cappingKeepsTheMark() {
        Player attacker = mock(Player.class);
        Npc victim = mock(Npc.class);
        CombatDamage marked = new CombatDamage(attacker, victim, CombatDamageType.RANGED, OptionalInt.of(9), true)
                .withLaunchExperience();
        CombatDamage capped = marked.cappedAt(4);
        assertEquals(4, capped.getRawAmount());
        assertTrue(capped.hasLaunchExperience());

        CombatDamage unmarked = new CombatDamage(attacker, victim, CombatDamageType.RANGED, OptionalInt.of(9), true);
        assertFalse(unmarked.cappedAt(4).hasLaunchExperience());
    }

    @Test
    void aDefenceHooksReplacementKeepsTheMark() {
        Player attacker = mock(Player.class);
        Npc victim = mock(Npc.class);
        CombatAttack<Player> source = mock(CombatAttack.class);
        CombatDamage marked = new CombatDamage(attacker, victim, CombatDamageType.MELEE, OptionalInt.of(6), true)
                .withLaunchExperience();
        CombatDamageAction action = new CombatDamageAction(marked, source, true);
        action.setDamage(new CombatDamage(attacker, victim, CombatDamageType.MELEE, OptionalInt.of(2), true));
        assertTrue(action.getDamage().hasLaunchExperience(), "a replaced hit is not awarded again on delivery");
        assertEquals(2, action.getDamage().getRawAmount());
        action.setDamage(null);
        assertEquals(null, action.getDamage());

        CombatDamage unmarked = new CombatDamage(attacker, victim, CombatDamageType.MELEE, OptionalInt.of(6), true);
        CombatDamageAction deferred = new CombatDamageAction(unmarked, source, true);
        deferred.setDamage(new CombatDamage(attacker, victim, CombatDamageType.MELEE, OptionalInt.of(2), true));
        assertFalse(deferred.getDamage().hasLaunchExperience(), "a deferred hit's replacement is awarded on delivery");
    }

    @Test
    void theAppliedHitKeepsTheMark() {
        for (boolean launchExperience : new boolean[] {true, false}) {
            Npc npc = mock(Npc.class, RETURNS_DEEP_STUBS);
            Player shooter = mock(Player.class, RETURNS_DEEP_STUBS);
            AtomicLong tick = new AtomicLong(100);
            NpcCombatContext combat = new NpcCombatContext(npc);
            when(npc.getCombat()).thenReturn(combat);
            when(npc.getWorld().getCurrentTick()).thenAnswer(call -> tick.get());
            when(npc.getState()).thenReturn(EntityState.ACTIVE);
            when(npc.isAlive()).thenReturn(true);
            when(npc.getHealth()).thenReturn(5);
            MobReferenceFixtures.register(npc, 1);
            MobReferenceFixtures.register(shooter, 1);
            when(shooter.asPlr()).thenReturn(shooter);
            CombatAttack<Player> source = mock(CombatAttack.class);
            when(source.getAttacker()).thenReturn(shooter);
            when(source.getVictim()).thenReturn(npc);
            doCallRealMethod().when(source).getHistory();
            CombatDamage hit = new CombatDamage(shooter, npc, CombatDamageType.RANGED, OptionalInt.of(8), true);
            if (launchExperience) {
                hit = hit.withLaunchExperience();
            }

            hit.apply(source);

            ArgumentCaptor<CombatDamage> applied = ArgumentCaptor.forClass(CombatDamage.class);
            verify(source).onDamageApplied(applied.capture());
            assertEquals(5, applied.getValue().getRawAmount(), "the applied hit is capped to the remaining health");
            assertEquals(launchExperience, applied.getValue().hasLaunchExperience());
        }
    }
}
