package io.luna.game.model.mob.movement.wandering;

import io.luna.game.action.Action;
import io.luna.game.action.ActionQueue;
import io.luna.game.model.Direction;
import io.luna.game.model.Position;
import io.luna.game.model.area.Area;
import io.luna.game.model.area.SimpleBoxArea;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.movement.WalkingNavigator;
import io.luna.util.Rational;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * Covers how NPCs stroll to random tiles of their wander area, and how they get back to it after combat.
 *
 * @author lare96
 */
class DumbWanderingActionTest {

    private Npc npc;
    private Area area;
    private WalkingNavigator navigator;
    private DumbWanderingAction action;

    @BeforeEach
    void setUp() {
        npc = mock(Npc.class, RETURNS_DEEP_STUBS);
        area = mock(Area.class);
        navigator = npc.getNavigator();
        when(npc.getPosition()).thenReturn(new Position(110, 110));
        when(area.randomPosition()).thenReturn(new Position(100, 100));
        when(npc.isWandering()).thenReturn(true);
        when(npc.getWalking().isEmpty()).thenReturn(true);
        when(npc.getCombat().getTarget()).thenReturn(null);
        when(npc.getInteractingWith()).thenReturn(null);
        action = new DumbWanderingAction(npc, area, WanderingFrequency.RAPID);
    }

    @Test
    void displacedNpcCanCrossTilesOutsideItsWanderArea() {
        when(navigator.step(Direction.SOUTH_WEST)).thenReturn(true);
        action.run();
        verify(navigator).step(Direction.SOUTH_WEST);
        verifyNoMoreInteractions(navigator);
    }

    @Test
    void blockedDiagonalFallsBackToHorizontalThenVertical() {
        when(navigator.step(Direction.SOUTH)).thenReturn(true);
        action.run();
        InOrder order = inOrder(navigator);
        order.verify(navigator).step(Direction.SOUTH_WEST);
        order.verify(navigator).step(Direction.WEST);
        order.verify(navigator).step(Direction.SOUTH);
        order.verifyNoMoreInteractions();
    }

    @Test
    void successfulHorizontalFallbackQueuesOnlyOneStep() {
        when(navigator.step(Direction.WEST)).thenReturn(true);
        action.run();
        verify(navigator).step(Direction.SOUTH_WEST);
        verify(navigator).step(Direction.WEST);
        verify(navigator, never()).step(Direction.SOUTH);
    }

    @Test
    void differentPlaneDoesNotQueueMovement() {
        when(area.randomPosition()).thenReturn(new Position(100, 100, 1));
        action.run();
        verifyNoInteractions(navigator);
    }

    @Test
    void combatAndExistingMovementKeepOwnership() {
        when(npc.getCombat().inCombat()).thenReturn(true);
        action.run();
        when(npc.getCombat().inCombat()).thenReturn(false);
        when(npc.getWalking().isEmpty()).thenReturn(false);
        action.run();
        verifyNoInteractions(navigator);
    }

    @Test
    void npcKeepsWalkingToItsDestinationBetweenRolls() {
        WanderingFrequency once = mock(WanderingFrequency.class);
        when(once.getStrollChance()).thenReturn(Rational.ALWAYS, new Rational(0, 1));
        when(navigator.step(any())).thenReturn(true);
        action = new DumbWanderingAction(npc, area, once);
        for (int x = 103; x >= 100; x--) {
            when(npc.getPosition()).thenReturn(new Position(x, 100));
            action.run();
        }
        action.run();
        verify(area).randomPosition();
        verify(navigator, times(3)).step(Direction.WEST);
        verifyNoMoreInteractions(navigator);
    }

    @Test
    void npcPicksANewDestinationOnTheWay() {
        when(area.randomPosition()).thenReturn(new Position(100, 110), new Position(120, 110));
        when(navigator.step(any())).thenReturn(true);
        action.run();
        action.run();
        InOrder order = inOrder(navigator);
        order.verify(navigator).step(Direction.WEST);
        order.verify(navigator).step(Direction.EAST);
    }

    @Test
    void npcRollsForANewDestinationEveryTickAtOneInEight() {
        assertEquals(1, action.getDelay());
        assertEquals(0.125, WanderingFrequency.NORMAL.getStrollChance().doubleValue());
    }

    @Test
    void npcStaysWithThePlayerItFacesUntilThePlayerLeaves() {
        Player customer = mock(Player.class);
        when(npc.size()).thenReturn(1);
        when(npc.getInteractingWith()).thenReturn(customer);
        when(customer.isWithinDistance(npc, 2)).thenReturn(true);
        action.run();
        verifyNoInteractions(navigator);
        verify(npc, never()).interact(null);

        when(customer.isWithinDistance(npc, 2)).thenReturn(false);
        action.run();
        verify(npc).interact(null);
        verify(navigator).step(Direction.SOUTH_WEST);
    }

    @Test
    void npcStandsStillWithoutADestination() {
        WanderingFrequency never = mock(WanderingFrequency.class);
        when(never.getStrollChance()).thenReturn(new Rational(0, 1));
        new DumbWanderingAction(npc, area, never).run();
        verifyNoInteractions(area, navigator);
    }

    @Test
    void wanderAreaIsOnTheFloorOfTheSpawn() {
        SimpleBoxArea wanderArea = startedArea(5);
        assertEquals(1, wanderArea.getPlane());
        assertTrue(wanderArea.contains(new Position(3210, 3489, 1)));
        assertFalse(wanderArea.contains(new Position(3211, 3489, 1)));
        assertEquals(1, wanderArea.randomPosition().getZ());
    }

    @Test
    void widestSpawnRangeStillStrolls() {
        assertTrue(startedArea(38).contains(new Position(3243, 3532, 1)));
    }

    /**
     * Starts wandering for an NPC that spawns on the first floor, and returns the area it strolls in.
     */
    private static SimpleBoxArea startedArea(int radius) {
        try {
            Npc guard = mock(Npc.class);
            ActionQueue actions = mock(ActionQueue.class);
            set(Mob.class, guard, "actions", actions);
            set(Npc.class, guard, "basePosition", new Position(3205, 3494, 1));
            doCallRealMethod().when(guard).startWandering(anyInt(), any());
            guard.startWandering(radius, WanderingFrequency.NORMAL);
            ArgumentCaptor<Action<?>> started = ArgumentCaptor.captor();
            verify(actions).submitIfAbsent(started.capture());
            Field areaField = DumbWanderingAction.class.getDeclaredField("area");
            areaField.setAccessible(true);
            return (SimpleBoxArea) areaField.get(assertInstanceOf(DumbWanderingAction.class, started.getValue()));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void set(Class<?> type, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void playersDoNotAcquireNpcRecoveryBehavior() {
        Player player = mock(Player.class, RETURNS_DEEP_STUBS);
        when(player.getPosition()).thenReturn(new Position(110, 110));
        new DumbWanderingAction(player, area, WanderingFrequency.RAPID).wander();
        verify(area, never()).randomPosition();
        verify(player.getNavigator(), never()).step(any());
    }
}
