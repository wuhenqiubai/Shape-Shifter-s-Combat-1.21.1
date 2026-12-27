package net.jackcooper.shape_shifters_combat.network;

import io.netty.buffer.Unpooled;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;

/**
 * 1.21.1 payload-based replacement for the removed 1.20.1 {@code (Identifier, PacketByteBuf)} networking calls.
 * Every channel is carried by one generic byte-container payload, registered on first use on each side.
 */
public final class ChannelPackets {
    private static final int MAX_SIZE = 1024 * 1024;
    private static final ConcurrentHashMap<Identifier, CustomPayload.Id<Payload>> IDS = new ConcurrentHashMap<>();
    private static final Set<Identifier> REGISTERED_S2C = ConcurrentHashMap.newKeySet();
    private static final Set<Identifier> REGISTERED_C2S = ConcurrentHashMap.newKeySet();

    private record Payload(CustomPayload.Id<Payload> id, PacketByteBuf data) implements CustomPayload {
        @Override
        public CustomPayload.Id<? extends CustomPayload> getId() { return id; }
    }

    public interface ServerHandler {
        void receive(MinecraftServer server, ServerPlayerEntity player, ServerPlayNetworkHandler handler, PacketByteBuf buf);
    }

    public interface ClientHandler {
        void receive(MinecraftClient client, ClientPlayNetworkHandler handler, PacketByteBuf buf);
    }

    private ChannelPackets() {}

    private static CustomPayload.Id<Payload> id(Identifier channel) {
        return IDS.computeIfAbsent(channel, CustomPayload.Id::new);
    }

    private static PacketCodec<RegistryByteBuf, Payload> codecFor(CustomPayload.Id<Payload> id) {
        return PacketCodec.of(
                (Payload payload, RegistryByteBuf buf) -> {
                    PacketByteBuf src = payload.data();
                    buf.writeBytes(src, src.readerIndex(), src.readableBytes());
                },
                buf -> {
                    int length = buf.readableBytes();
                    if (length > MAX_SIZE) {
                        throw new IllegalArgumentException(
                                "Payload " + id.id() + " may not be larger than " + MAX_SIZE + " bytes, got " + length);
                    }
                    byte[] bytes = new byte[length];
                    buf.readBytes(bytes);
                    return new Payload(id, new PacketByteBuf(Unpooled.wrappedBuffer(bytes)));
                });
    }

    public static void registerS2C(Identifier channel) {
        if (REGISTERED_S2C.add(channel)) {
            CustomPayload.Id<Payload> id = id(channel);
            PayloadTypeRegistry.playS2C().register(id, codecFor(id));
        }
    }

    public static void registerC2S(Identifier channel) {
        if (REGISTERED_C2S.add(channel)) {
            CustomPayload.Id<Payload> id = id(channel);
            PayloadTypeRegistry.playC2S().register(id, codecFor(id));
        }
    }

    public static Set<Identifier> registeredS2C() { return Set.copyOf(REGISTERED_S2C); }

    public static Set<Identifier> registeredC2S() { return Set.copyOf(REGISTERED_C2S); }

    public static void send(ServerPlayerEntity player, Identifier channel, PacketByteBuf buf) {
        registerS2C(channel);
        ServerPlayNetworking.send(player, new Payload(id(channel), buf));
    }

    public static void sendToServer(Identifier channel, PacketByteBuf buf) {
        registerC2S(channel);
        ClientPlayNetworking.send(new Payload(id(channel), buf));
    }

    public static boolean canSend(ServerPlayerEntity player, Identifier channel) {
        registerS2C(channel);
        return ServerPlayNetworking.canSend(player, id(channel));
    }

    public static boolean canSendToServer(Identifier channel) {
        registerC2S(channel);
        return ClientPlayNetworking.canSend(id(channel));
    }

    public static void registerGlobalReceiver(Identifier channel, ServerHandler handler) {
        registerC2S(channel);
        ServerPlayNetworking.registerGlobalReceiver(id(channel), (payload, context) -> {
            MinecraftServer server = context.server();
            ServerPlayerEntity player = context.player();
            ServerPlayNetworkHandler networkHandler = player.networkHandler;
            server.execute(() -> handler.receive(server, player, networkHandler, payload.data()));
        });
    }

    public static void registerGlobalReceiver(Identifier channel, ClientHandler handler) {
        registerS2C(channel);
        ClientPlayNetworking.registerGlobalReceiver(id(channel), (payload, context) -> {
            MinecraftClient client = context.client();
            client.execute(() -> handler.receive(client, client.getNetworkHandler(), payload.data()));
        });
    }
}
