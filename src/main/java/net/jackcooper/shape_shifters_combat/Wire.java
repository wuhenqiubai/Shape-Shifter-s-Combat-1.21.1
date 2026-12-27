package net.jackcooper.shape_shifters_combat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Card;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.jackcooper.shape_shifters_combat.game.RoomSettings;
import net.jackcooper.shape_shifters_combat.network.ChannelPackets;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.MutableText;
import net.minecraft.text.PlainTextContent;
import net.minecraft.text.Text;
import net.minecraft.text.TextContent;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.Identifier;

public final class Wire {
    public static final Identifier ACTION = Identifier.of(ShapeShiftersCombat.MOD_ID, "command_v2");
    public static final Identifier STATE = Identifier.of(ShapeShiftersCombat.MOD_ID, "state_v2");
    public static final Identifier PROMOTIONS = Identifier.of(ShapeShiftersCombat.MOD_ID, "promotions_v2");
    // Keep translatable components intact until each viewer resolves them in their own language.
    private static final TextAdapter TEXT = new TextAdapter();
    private static final Gson JSON = new GsonBuilder()
            .registerTypeHierarchyAdapter(Text.class, TEXT)
            .registerTypeAdapter(Form.class, (JsonSerializer<Form>) (form, type, context) -> new JsonPrimitive(form.id))
            .registerTypeAdapter(Card.class, (JsonSerializer<Card>) (card, type, context) -> new JsonPrimitive(card.id))
            .create();

    private static <T> JsonDeserializer<T> resolve(Map<String, T> entries) {
        return (value, type, context) -> {
            T result = entries.get(value.getAsString());
            if (result == null) throw new IllegalArgumentException("Unknown combat ID " + value);
            return result;
        };
    }

    public static String encode(State state) { return JSON.toJson(state); }

    public static Gson decoder(Catalog book) {
        return new GsonBuilder()
                .registerTypeHierarchyAdapter(Text.class, TEXT)
                .registerTypeAdapter(Form.class, resolve(book.forms))
                .registerTypeAdapter(Card.class, resolve(book.cards))
                .create();
    }

    public record Command(UUID room, String action, int a, int b, String target) {}
    public enum GuestStatus {
        SEATED, BUSY, INVITED, AVAILABLE, OFFLINE;

        public final String translationKey = "shape_shifters_combat.status." + name().toLowerCase(Locale.ROOT);
    }
    public record Guest(String name, GuestStatus status, String relation, UUID uuid) {}
    public record Directory(int tab, String search, int page, int pages, int friends, int requests, List<Guest> guests) {}
    public enum Mode { HALL, PRIVATE, MASTER, PUBLIC }
    public record Lobby(String host, List<String> members, Directory directory, int seconds, Mode mode,
                        Text notice, int me, int readyMask, int revision, int queueSize, int queueSeconds,
                        RoomSettings settings) {
        public boolean hall() { return mode == Mode.HALL; }
        public boolean master() { return mode == Mode.MASTER; }
        public boolean queued() { return queueSeconds >= 0; }
        public boolean ready(int index) { return (readyMask & (1 << index)) != 0; }
        public boolean guestsReady() { return Integer.bitCount(readyMask >>> 1) == members.size() - 1; }
    }
    public record Seat(String name, boolean bot, int hp, int level, int rank, boolean ready) {}
    // Cast cells are captured at resolution time and mirrored for the other player.
    public record Unit(int id, boolean enemy, Piece piece, int cell, int hp, int max, int aim, boolean skill, int stun,
                       int ringTicks, int burnTicks, boolean healing, int charge, int goal, List<Integer> trajectory,
                       int recovered, int tauntTicks, int taunterId, int shield, int markedTicks, int bindLockTicks, int tauntDuration,
                       boolean exchanged) {}
    public enum Phase { PLAN, FIGHT, RESULT, END }
    public record View(Phase phase, int round, int seconds, int me, int opponent, boolean echo, int coins,
                       int xp, boolean lock, Form[] shop, Piece[] slots, List<Seat> seats, List<Unit> units, Text notice,
                       List<Card> offers, List<Card> cards, int freeRolls, int[] shopHints, int saleBonus, int nextBoard,
                       int watching, int stepTicks, int battleSeconds) {
        public boolean spectating() { return watching >= 0; }
        public int perspective() { return spectating() ? watching : me; }

        // Combat snapshots keep fallen fighters and mirror enemy flags for the current viewer.
        public Map<Bond, Integer> opponentBonds() {
            if (opponent < 0 || (phase != Phase.FIGHT && phase != Phase.RESULT)) return Map.of();
            Piece[] lineup = new Piece[Board.HOME];
            int i = 0;
            for (Unit unit : units) {
                if (unit.enemy() && !unit.piece().form().summon()) lineup[i++] = unit.piece();
            }
            Map<Bond, Integer> counts = Bond.count(lineup);
            counts.entrySet().removeIf(e -> e.getKey().level(e.getValue()) == 0);
            return counts;
        }
    }
    public record State(UUID room, boolean open, Lobby lobby, View game) {}
    public record Promotion(int seat, Piece piece, int slot) {}

    // A promotion is a one-shot event. Do not replay it on reconnect or resend it in each combat snapshot.
    public static void sendPromotions(ServerPlayerEntity player, UUID room, List<Promotion> events) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(room).writeString(JSON.toJson(events), 131072);
        ChannelPackets.send(player, PROMOTIONS, buf);
    }

    public static Command read(PacketByteBuf buf) {
        Command cmd = new Command(buf.readUuid(), buf.readString(16), buf.readVarInt(), buf.readVarInt(), buf.readString(128));
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing data in shape_shifters_combat command");
        return cmd;
    }

    public static PacketByteBuf write(Command cmd) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(cmd.room).writeString(cmd.action).writeVarInt(cmd.a).writeVarInt(cmd.b).writeString(cmd.target, 128);
        return buf;
    }

    public static void send(ServerPlayerEntity player, UUID room, boolean open, Lobby lobby, View game, Catalog initial) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeBoolean(initial != null);
        if (initial != null) buf.writeString(initial.encoded, Catalog.MAX_CHARS);
        buf.writeString(encode(new State(room, open, lobby, game)), 131072);
        ChannelPackets.send(player, STATE, buf);
    }

    // 1.21's Text.Serializer goes through registry codecs; keep wire text codec registry-free and headless-safe.
    private static final class TextAdapter implements JsonSerializer<Text>, JsonDeserializer<Text> {
        @Override
        public JsonElement serialize(Text text, Type type, JsonSerializationContext context) {
            JsonObject out = new JsonObject();
            TextContent content = text.getContent();
            if (content instanceof TranslatableTextContent translatable) {
                out.addProperty("translate", translatable.getKey());
                if (translatable.getFallback() != null) out.addProperty("fallback", translatable.getFallback());
                Object[] args = translatable.getArgs();
                if (args.length > 0) {
                    JsonArray with = new JsonArray();
                    for (Object arg : args) {
                        if (arg instanceof Text nested) with.add(serialize(nested, type, context));
                        else if (arg instanceof Number number) with.add(new JsonPrimitive(number));
                        else if (arg instanceof Boolean bool) with.add(new JsonPrimitive(bool));
                        else with.add(new JsonPrimitive(String.valueOf(arg)));
                    }
                    out.add("with", with);
                }
            } else if (content instanceof PlainTextContent plain) {
                if (!plain.string().isEmpty()) out.addProperty("text", plain.string());
            } else {
                out.addProperty("text", text.getString());
            }
            if (!text.getSiblings().isEmpty()) {
                JsonArray extra = new JsonArray();
                for (Text sibling : text.getSiblings()) extra.add(serialize(sibling, type, context));
                out.add("extra", extra);
            }
            return out;
        }

        @Override
        public Text deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
            if (json.isJsonPrimitive()) return Text.literal(json.getAsString());
            JsonObject obj = json.getAsJsonObject();
            MutableText text;
            if (obj.has("translate")) {
                String key = obj.get("translate").getAsString();
                String fallback = obj.has("fallback") ? obj.get("fallback").getAsString() : null;
                Object[] args = new Object[0];
                if (obj.has("with") && obj.get("with").isJsonArray()) {
                    JsonArray array = obj.getAsJsonArray("with");
                    args = new Object[array.size()];
                    for (int i = 0; i < args.length; i++) {
                        JsonElement arg = array.get(i);
                        if (arg.isJsonObject()) args[i] = deserialize(arg, type, context);
                        else if (arg.isJsonPrimitive()) {
                            JsonPrimitive primitive = arg.getAsJsonPrimitive();
                            args[i] = primitive.isString() ? primitive.getAsString()
                                    : primitive.isNumber() ? primitive.getAsNumber() : primitive.getAsBoolean();
                        } else args[i] = arg.toString();
                    }
                }
                text = fallback == null ? Text.translatable(key, args) : Text.translatableWithFallback(key, fallback, args);
            } else {
                text = Text.literal(obj.has("text") ? obj.get("text").getAsString() : "");
            }
            if (obj.has("extra")) {
                for (JsonElement extra : obj.getAsJsonArray("extra")) text.append(deserialize(extra, type, context));
            }
            return text;
        }
    }

    private Wire() {}
}
