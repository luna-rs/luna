package io.luna.net.msg.login;

import com.google.common.base.Strings;
import io.luna.LunaContext;
import io.luna.game.model.mob.PlayerCredentials;
import io.luna.net.client.Client;
import io.luna.net.client.LoginClient;
import io.luna.net.codec.ByteMessage;
import io.luna.net.codec.IsaacCipher;
import io.luna.net.codec.ProgressiveMessageDecoder;
import io.luna.net.msg.GameMessageRepository;
import io.luna.util.GsonUtils;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.timeout.ReadTimeoutException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.math.BigInteger;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Random;

import static com.google.common.base.Preconditions.checkState;

/**
 * A {@link ByteToMessageDecoder} implementation that decodes a {@link LoginRequestMessage}.
 *
 * @author lare96
 */
public final class LoginDecoder extends ProgressiveMessageDecoder<LoginDecoder.DecodeState> {

    /**
     * A data class representing an RSA key-pair.
     */
    private static final class RsaPair {

        /**
         * The modulus.
         */
        private final String modulus;

        /**
         * The exponent.
         */
        private final String exponent;

        /**
         * Creates a new {@link RsaPair}.
         *
         * @param modulus The modulus.
         * @param exponent The exponent.
         */
        private RsaPair(String modulus, String exponent) {
            this.modulus = modulus;
            this.exponent = exponent;
        }

        /**
         * @return The modulus as a {@link BigInteger}.
         */
        public BigInteger computeModulus() {
            return new BigInteger(modulus);
        }

        /**
         * @return The exponent as a {@link BigInteger}.
         */
        public BigInteger getExponent() {
            return new BigInteger(exponent);
        }
    }

    static {
        try {
            // Initializes RSA modulus and exponent values.
            Path rsaPath = Paths.get("data", "net", "rsa", "rsapriv.json");
            RsaPair rsaPair = GsonUtils.readAsType(rsaPath, RsaPair.class);
            RSA_MOD = rsaPair.computeModulus();
            RSA_EXP = rsaPair.getExponent();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * An enumerated type representing login decoder states.
     */
    enum DecodeState {
        HANDSHAKE,
        LOGIN_TYPE,
        RSA_BLOCK
    }

    /**
     * The asynchronous logger.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * The private RSA modulus value.
     */
    private static final BigInteger RSA_MOD;

    /**
     * The private RSA exponent value.
     */
    private static final BigInteger RSA_EXP;

    /**
     * A cryptographically secure RNG.
     */
    private static final Random RANDOM = new SecureRandom();

    /**
     * The size of the RSA block.
     */
    private int rsaBlockSize;

    /**
     * Whether this request uses the client's reconnect login form.
     */
    private boolean reconnecting;

    /**
     * The challenge issued to this connection during its login handshake.
     */
    private long serverChallenge;

    /**
     * If a complete request is waiting for authentication and protocol installation.
     */
    private boolean authenticating;

    /**
     * If this decoder paused automatic reads while authentication is pending.
     */
    private boolean resumeAutoRead;

    /**
     * The context instance.
     */
    private final LunaContext context;

    /**
     * The message repository.
     */
    private final GameMessageRepository repository;

    /**
     * Creates a new {@link LoginDecoder}.
     *
     * @param context The context instance.
     * @param repository The message repository.
     */
    public LoginDecoder(LunaContext context, GameMessageRepository repository) {
        super(DecodeState.HANDSHAKE);
        this.context = context;
        this.repository = repository;
    }

    @Override
    protected Object decodeMsg(ChannelHandlerContext ctx, ByteBuf in, DecodeState state) {
        if (authenticating) {
            return null;
        }
        switch (state) {
            case HANDSHAKE:
                decodeHandshake(ctx, in);
                break;
            case LOGIN_TYPE:
                decodeLoginType(ctx, in);
                break;
            case RSA_BLOCK:
                return decodeRsaBlock(ctx, in);

        }
        return null;
    }

    @Override
    protected void resetState() {
        rsaBlockSize = 0;
        serverChallenge = 0;
        reconnecting = false;
    }

    @Override
    protected void handlerRemoved0(ChannelHandlerContext ctx) throws Exception {
        super.handlerRemoved0(ctx);
        if (resumeAutoRead) {
            ctx.channel().config().setAutoRead(true);
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
        String message = cause.getMessage();
        boolean ignoreMessage = Strings.isNullOrEmpty(message) && cause instanceof ReadTimeoutException;
        if (!ignoreMessage) {
            logger.error("An error was thrown by the login decoder!", cause);
        }
        ctx.channel().close();
    }

    /**
     * Decodes the handshake.
     *
     * @param ctx The channel handler context.
     * @param in The buffer to read data from.
     */
    private void decodeHandshake(ChannelHandlerContext ctx, ByteBuf in) {
        if (in.readableBytes() >= 2) {
            int opcode = in.readUnsignedByte();
            @SuppressWarnings("unused") int nameHash = in.readUnsignedByte();

            checkState(opcode == 14, "opcode != 14");
            ctx.channel().attr(Client.KEY).set(new LoginClient(ctx.channel(), context, repository));

            ByteBuf msg = ByteMessage.pooledBuffer(17);
            serverChallenge = RANDOM.nextLong();
            try {
                msg.writeLong(0);
                msg.writeByte(0);
                msg.writeLong(serverChallenge);
            } finally {
                ctx.writeAndFlush(msg);
            }

            checkpoint(DecodeState.LOGIN_TYPE);
        }
    }

    /**
     * Decodes the login type and RSA block size.
     *
     * @param ctx The channel handler context.
     * @param in The buffer to read data from.
     */
    private void decodeLoginType(ChannelHandlerContext ctx, ByteBuf in) {
        if (in.readableBytes() >= 2) {
            int loginType = in.readUnsignedByte();
            checkState(loginType == 16 || loginType == 18, "loginType != 16 or 18");
            reconnecting = loginType == 18;

            rsaBlockSize = in.readUnsignedByte();
            checkState((rsaBlockSize - 40) > 0, "(rsaBlockSize - 40) <= 0");

            checkpoint(DecodeState.RSA_BLOCK);
        }
    }

    /**
     * Decodes the RSA block.
     *
     * @param ctx The channel handler context.
     * @param in The buffer to read data from.
     * @return The decoded login response message.
     */
    private Object decodeRsaBlock(ChannelHandlerContext ctx, ByteBuf in) {
        if (in.readableBytes() >= rsaBlockSize) {

            int magicId = in.readUnsignedByte();
            checkState(magicId == 255, "magicId != 255");

            int clientVersion = in.readUnsignedShort();
            checkState(clientVersion == 377, "clientVersion != 377");

            int memoryVersion = in.readUnsignedByte();

            for (int i = 0; i < 9; i++) {
                in.readInt();
            }

            int expectedSize = in.readUnsignedByte();
            rsaBlockSize -= 41;
            checkState(expectedSize == rsaBlockSize, "expectedSize != rsaBlockSize");

            byte[] rsaBytes = new byte[rsaBlockSize];
            in.readBytes(rsaBytes);

            ByteBuf rsaBuffer = ByteMessage.pooledBuffer();
            try {
                rsaBuffer.writeBytes(new BigInteger(rsaBytes).modPow(RSA_EXP, RSA_MOD).toByteArray());

                int rsaOpcode = rsaBuffer.readUnsignedByte();
                checkState(rsaOpcode == 10, "rsaOpcode != 10");

                long clientHalf = rsaBuffer.readLong();
                long serverHalf = rsaBuffer.readLong();
                if (serverHalf != serverChallenge) {
                    authenticating = true;
                    ctx.close();
                    return null;
                }

                int[] isaacSeed = {(int) (clientHalf >> 32), (int) clientHalf, (int) (serverHalf >> 32),
                        (int) serverHalf};

                IsaacCipher decryptor = new IsaacCipher(isaacSeed);
                for (int i = 0; i < isaacSeed.length; i++) {
                    isaacSeed[i] += 50;
                }
                IsaacCipher encryptor = new IsaacCipher(isaacSeed);

                @SuppressWarnings("unused") int uid = rsaBuffer.readInt();

                ByteMessage msg = ByteMessage.wrap(rsaBuffer);
                String username = msg.getString().toLowerCase(Locale.ROOT).trim();
                String password = PlayerCredentials.normalizePassword(msg.getString());

                authenticating = true;
                resumeAutoRead = ctx.channel().config().isAutoRead();
                if (resumeAutoRead) {
                    ctx.channel().config().setAutoRead(false);
                }

                return new LoginRequestMessage(username,
                        password, encryptor, decryptor, ctx.channel().pipeline(), memoryVersion == 1, reconnecting);
            } finally {
                rsaBuffer.release();
            }
        }
        return null;
    }

}
