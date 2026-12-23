package io.mcge.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.nio.charset.StandardCharsets;

/**
 * MCGE 客户端校验模组入口（1.21.11 Fabric，装进服主分发的客户端）。
 *
 * 职责（D009）：
 *   1. 收到 `mcge:attest` 挑战 → 用 AttestMac 算应答 → 回发
 *   2. 收到 `mcge:telemetry_req` → 回传布尔与 hash 摘要（不传路径/进程名/模组列表/按键）
 *
 * 红线：应答与遥测**不可信**，只作信誉降采样信号与加档信号，
 * 不免检、不免回拉、不免封、不作证据（D008）。
 *
 * 本文件按 1.21.11 **Mojang 官方映射**书写（build.gradle 用 loom.officialMojangMappings()）：
 *   CustomPacketPayload / Type / StreamCodec / RegistryFriendlyByteBuf / ResourceLocation
 * 与 Yarn 名（CustomPayload / Id / PacketCodec / RegistryByteBuf / Identifier）一一对应。
 */
public final class McgeAttestClient implements ClientModInitializer {

    public static final String MOD_VERSION = "1.0.0";
    /** 与服务端 config.yml 的 attest.secret 必须一致；可逆向是已知事实（D008）。 */
    private static final String SECRET = "<构建时注入>";
    private static final byte[] SECRET_BYTES = SECRET.getBytes(StandardCharsets.UTF_8);

    /** S→C 挑战 / C→S 应答共用同一 payload 类型（双向通道同 id）。 */
    public record AttestPayload(byte[] data) implements CustomPacketPayload {
        private static final int MAX = AttestCodec.MAX_PACKET_BYTES;
        public static final StreamCodec<RegistryFriendlyByteBuf, AttestPayload> CODEC = StreamCodec.of(
                (buf, value) -> buf.writeByteArray(value.data()),
                buf -> new AttestPayload(buf.readByteArray(MAX)));
        public static final Type<AttestPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcge", "attest"), CODEC);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record TelemetryPayload(byte[] data) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, TelemetryPayload> CODEC = StreamCodec.of(
                (buf, value) -> buf.writeByteArray(value.data()),
                buf -> new TelemetryPayload(buf.readByteArray(64)));
        public static final Type<TelemetryPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcge", "telemetry"), CODEC);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record TelemetryRequestPayload(byte[] data) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, TelemetryRequestPayload> CODEC = StreamCodec.of(
                (buf, value) -> buf.writeByteArray(value.data()),
                buf -> new TelemetryRequestPayload(buf.readByteArray(64)));
        public static final Type<TelemetryRequestPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcge", "telemetry_req"), CODEC);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    @Override
    public void onInitializeClient() {
        // 注册 payload 类型，否则 Fabric 会忽略服务端发来的未声明通道
        PayloadTypeRegistry.playS2C().register(AttestPayload.TYPE, AttestPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(AttestPayload.TYPE, AttestPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(TelemetryRequestPayload.TYPE, TelemetryRequestPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(TelemetryPayload.TYPE, TelemetryPayload.CODEC);

        // 挑战：解析 → 算 MAC → 回发应答
        ClientPlayNetworking.registerGlobalReceiver(AttestPayload.TYPE, (payload, context) -> {
            try {
                AttestCodec.Challenge c = AttestCodec.decodeChallenge(payload.data());
                if (c.version != AttestCodec.VERSION) return;
                if (c.protocolVersion != AttestCodec.PROTOCOL_VERSION) return;

                Minecraft mc = Minecraft.getInstance();
                String uuid = mc.getUser().getProfileId().toString();
                long clientTime = System.currentTimeMillis();

                byte[] mac = AttestMac.responseMac(SECRET_BYTES, c, uuid, MOD_VERSION, clientTime);
                AttestCodec.Response resp = new AttestCodec.Response(
                        AttestCodec.VERSION, c.nonce, uuid, AttestCodec.PROTOCOL_VERSION,
                        c.sessionId, clientTime, MOD_VERSION, mac);
                byte[] out = AttestCodec.encodeResponse(resp);

                // 只在服务端声明了该通道时发送；声明由 MCGE 服务端插件发 minecraft:register 完成
                if (ClientPlayNetworking.canSend(AttestPayload.TYPE)) {
                    ClientPlayNetworking.send(new AttestPayload(out));
                }
            } catch (AttestCodec.CodecException ignored) {
                // 坏包直接丢弃；不静默吞异常的前提下也不刷屏
            }
        });

        // ESCALATED 时服务端拉一路遥测：只回布尔与 hash 摘要（D009 隐私边界）
        ClientPlayNetworking.registerGlobalReceiver(TelemetryRequestPayload.TYPE, (payload, context) -> {
            if (!ClientPlayNetworking.canSend(TelemetryPayload.TYPE)) return;
            ClientPlayNetworking.send(new TelemetryPayload(buildTelemetry()));
        });
    }

    /**
     * 遥测格式（与服务端口径一致）：inputHookOk:bool / focusLostRate:u8 /
     * localFlagBits:u32 / suspectHash:u8[8]。不上传任何文件路径、进程名、模组列表或按键。
     */
    private static byte[] buildTelemetry() {
        byte[] out = new byte[14];
        out[0] = 1;                              // inputHookOk
        out[1] = 0;                              // focusLostRate
        // localFlagBits (4) / suspectHash (8) 留 0：本版只作加档信号，不做本地扫描
        return out;
    }
}
