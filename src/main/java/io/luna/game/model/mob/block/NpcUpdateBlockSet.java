package io.luna.game.model.mob.block;

import com.google.common.collect.ImmutableList;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.block.UpdateFlagSet.UpdateFlag;
import io.luna.net.codec.ByteMessage;
import io.netty.buffer.ByteBuf;

/**
 * Handles encoding of all {@link UpdateBlock} types relevant to NPCs.
 * <p>
 * NPC update sets differ from player update sets in both order and available block types.
 * This class defines:
 * </p>
 *
 * <ul>
 *     <li>Which update blocks apply to NPCs.</li>
 *     <li>The order they must be encoded in.</li>
 *     <li>How each block is encoded for the NPC update mask.</li>
 * </ul>
 *
 * <p>
 * Shared NPC update blocks are cached during synchronization. Viewer-specific animations bypass that cache.
 * </p>
 *
 * @author lare96
 */
public final class NpcUpdateBlockSet extends AbstractUpdateBlockSet<Npc> {

    @Override
    public void addBlockSet(Npc npc, ByteMessage msg, UpdateState state, Player viewer) {
        if (npc.hasViewerSpecificAnimations() && npc.getFlagData().contains(UpdateFlag.ANIMATION)) {
            encodeBlockSet(npc, msg, state, viewer);
            return;
        }
        ByteBuf cachedBlock = npc.acquireCachedBlock();
        if (cachedBlock != null) {
            try {
                msg.putBytes(cachedBlock);
                return;
            } finally {
                cachedBlock.release();
            }
        }

        ByteMessage blockMsg = ByteMessage.raw();
        try {
            encodeBlockSet(npc, blockMsg, state, viewer);
            msg.putBytes(blockMsg);
            npc.cacheBlockIfAbsent(blockMsg);
        } finally {
            // Release the temporary buffer now that the cached copy has been made.
            blockMsg.release();
        }
    }

    @Override
    public void encodeBlock(Npc npc, UpdateBlock block, ByteMessage blockMsg, Player viewer) {
        if (block instanceof AnimationUpdateBlock animation) {
            animation.encodeNpcAnimation(blockMsg, npc.getAnimationFor(viewer));
        } else {
            block.encodeForNpc(blockMsg, npc.getBlockData());
        }
    }

    @Override
    public ImmutableList<UpdateBlock> computeBlocks() {
        return ImmutableList.of(
                new TransformUpdateBlock(),
                new InteractionUpdateBlock(),
                new PrimaryHitUpdateBlock(),
                new GraphicUpdateBlock(),
                new ForcedChatUpdateBlock(),
                new FacePositionUpdateBlock(),
                new AnimationUpdateBlock(),
                new SecondaryHitUpdateBlock()
        );
    }
}
