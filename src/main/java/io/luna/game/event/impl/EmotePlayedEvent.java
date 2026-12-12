package io.luna.game.event.impl;

import io.luna.game.model.mob.Player;

/**
 * Dispatched after an accepted emote button starts its animation.
 *
 * @author lare96
 */
public final class EmotePlayedEvent extends PlayerEvent {

    private final int animationId;

    public EmotePlayedEvent(Player player, int animationId) {
        super(player);
        this.animationId = animationId;
    }

    public int getAnimationId() {
        return animationId;
    }
}
