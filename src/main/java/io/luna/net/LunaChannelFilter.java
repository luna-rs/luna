package io.luna.net;

import com.google.common.collect.ConcurrentHashMultiset;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Multiset;
import io.luna.Luna;
import io.luna.game.persistence.IpBanList;
import io.luna.net.client.Client;
import io.luna.net.codec.ByteMessage;
import io.luna.net.msg.login.LoginResponse;
import io.luna.net.msg.login.LoginResponseMessage;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandler.Sharable;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.ipfilter.AbstractRemoteAddressFilter;
import io.netty.util.AttributeKey;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/**
 * An {@link AbstractRemoteAddressFilter} implementation that filters {@link Channel}s by the amount of active
 * connections they already have and whether or not they are blacklisted. A threshold is put on the amount of
 * successful connections allowed to be made in order to provide security from socket flooder attacks.
 * <p>
 * <strong>One instance of this class must be shared across all pipelines in order to ensure that every
 * channel is using the same multiset.</strong>
 *
 * @author lare96
 */
@Sharable
public final class LunaChannelFilter extends AbstractRemoteAddressFilter<InetSocketAddress> {

    /**
     * An attribute key used to retrieve this channel filter.
     */
    public static final AttributeKey<LunaChannelFilter> KEY = AttributeKey.valueOf("LunaChannelFilter.key");

    /**
     * Marks the single connection-count lease held until this channel closes.
     */
    private static final AttributeKey<String> ADMITTED_IP = AttributeKey.valueOf("LunaChannelFilter.admittedIp");

    private static final AttributeKey<String> IP_HASH = AttributeKey.valueOf("LunaChannelFilter.ipHash");

    /**
     * An immutable set containing whitelisted (filter bypassing) addresses.
     */
    public static final ImmutableSet<String> WHITELIST = ImmutableSet.of("127.0.0.1");

    /**
     * An attribute describing the login response for rejected channels.
     */
    private static final AttributeKey<LoginResponse> LOGIN_RESPONSE_KEY =
            AttributeKey.valueOf("LunaChannelFilter.loginResponseKey");

    /**
     * A concurrent multiset containing active connection counts.
     */
    private final Multiset<String> connections = ConcurrentHashMultiset.create();

    private final IpBanList ipBans;

    /**
     * Creates an admission filter backed by the world's loaded IP ban list.
     */
    public LunaChannelFilter(IpBanList ipBans) {
        this.ipBans = ipBans;
    }

    /**
     * Returns the persisted address identifier for an admitted channel, if any.
     */
    public static String getIpAddressHash(Channel channel) {
        return channel.hasAttr(IP_HASH) ? channel.attr(IP_HASH).get() : null;
    }

    @Override
    protected boolean accept(ChannelHandlerContext ctx, InetSocketAddress remoteAddress) throws Exception {
        LoginResponse rejection = admit(ctx.channel(), ipAddress(remoteAddress));
        if (rejection != null) {
            response(ctx, rejection);
        }
        return rejection == null;
    }

    /**
     * Applies the shared admission policy without writing transport-specific rejection bytes.
     * <p>
     * Desktop rejection uses the existing raw login response; the browser transport calls this only
     * after upgrading and frames its response. Repeated admission of the same channel is idempotent.
     * The synchronized check/increment prevents concurrent TCP and browser handshakes from exceeding
     * the same per-IP quota, and the close future releases that quota even if later setup fails.
     *
     * @param channel The TCP or upgraded WebSocket connection.
     * @param verifiedIp The verified numeric address used for both limits and account metadata.
     * @return The rejection response, or {@code null} when the connection was admitted.
     */
    public synchronized LoginResponse admit(Channel channel, String verifiedIp) {
        Client.setIpAddress(channel, verifiedIp);
        String address = Client.getIpAddress(channel);
        channel.attr(KEY).setIfAbsent(this);
        if (channel.attr(ADMITTED_IP).get() != null) {
            return null;
        }
        String addressHash = hashIpAddress(address);
        if (!WHITELIST.contains(address)) {
            if (connections.count(address) >= Luna.settings().game().connectionLimit()) {
                return LoginResponse.LOGIN_LIMIT_EXCEEDED;
            }
            if (ipBans.contains(addressHash)) {
                return LoginResponse.ACCOUNT_BANNED;
            }
        }
        channel.attr(IP_HASH).set(addressHash);
        channel.attr(ADMITTED_IP).set(address);
        connections.add(address);
        channel.closeFuture().addListener(it -> connections.remove(address));
        return null;
    }

    @Override
    protected ChannelFuture channelRejected(ChannelHandlerContext ctx, InetSocketAddress remoteAddress) {
        Channel channel = ctx.channel();

        // Retrieve the response message.
        LoginResponse response = channel.attr(LOGIN_RESPONSE_KEY).get();
        LoginResponseMessage msg = new LoginResponseMessage(response);

        // Write initial message.
        ByteBuf initialMsg = ByteMessage.pooledBuffer(Long.BYTES);
        try {
            initialMsg.writeLong(0);
        } finally {
            channel.write(initialMsg, channel.voidPromise());
        }

        // Write response message.
        return channel.writeAndFlush(msg);
    }

    /**
     * Retrieves the IP address.
     *
     * @param remoteAddress The socket address.
     * @return The IP address.
     */
    private String ipAddress(InetSocketAddress remoteAddress) {
        InetAddress inet = remoteAddress.getAddress();
        return inet.getHostAddress();
    }

    /**
     * Sets the {@code RESPONSE_KEY} attribute to the argued response.
     *
     * @param ctx The context containing the channel.
     * @param response The login response to set.
     */
    private void response(ChannelHandlerContext ctx, LoginResponse response) {
        Channel channel = ctx.channel();
        channel.attr(LOGIN_RESPONSE_KEY).set(response);
    }

    /**
     * Returns the identifier for a numeric address, or {@code null} if no real address was recorded.
     */
    public String hashIpAddress(String address) {
        return ipBans.hashAddress(address);
    }

    /**
     * Checks that a saved hash belongs to the current world key.
     */
    public void verifyIpHash(String hash) throws IOException {
        ipBans.verifyIpHash(hash);
    }

    /**
     * Persists an already hashed IP address to the blacklist.
     */
    public boolean banIpHash(String addressHash) throws IOException {
        return ipBans.add(addressHash);
    }
}
