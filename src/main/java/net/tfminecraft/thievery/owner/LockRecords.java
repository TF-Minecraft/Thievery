package net.tfminecraft.thievery.owner;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.tfminecraft.thievery.door.LockState;

/**
 * The JSON shapes of the three lock stores. Decoding is strict: anything unreadable throws
 * {@link IllegalArgumentException}, and callers load such a record as locked with an unresolved owner (rule 5).
 * Old jars read these files with Gson field binding, so the field names stay as they were and {@code ownerKind}
 * is simply ignored by them.
 */
public final class LockRecords {

    public static final String CONTAINER_OWNER = "owner";
    public static final String DOOR_OWNER = "ownerUUID";
    public static final String ENTITY_OWNER = "owner";
    public static final String OWNER_KIND = "ownerKind";

    private static final Gson GSON = new Gson();

    /**
     * A container record. {@code group} is the {@link LockGroups group} the lock was set to; null means the lock
     * follows the owner's current lock guild, as records written before groups do.
     */
    public record Container(OwnerCodec.Stored owner, LockState state, Map<UUID, String> accessMap, String group) {}

    public record Door(String key, double strength, OwnerCodec.Stored owner, Long unlockExpiryMs) {}

    /** An entity record; {@code group} as for {@link Container}. */
    public record Entity(OwnerCodec.Stored owner, LockState state, String group) {}

    /** The key of the stored lock group: a guild incarnation or a faction ID. */
    public static final String LOCK_GROUP = "lockGroup";
    /** The key of a faction group's founding time. Older jars ignore it and keep reading the bare ID. */
    public static final String LOCK_GROUP_FOUNDED = "lockGroupFounded";

    private LockRecords() {}

    public static Container decodeContainer(byte[] bytes) {
        JsonObject json = object(bytes);
        OwnerCodec.Stored owner = owner(json, CONTAINER_OWNER);
        return new Container(owner, state(json, owner), accessMap(json.get("accessMap")), group(json));
    }

    public static Entity decodeEntity(byte[] bytes) {
        JsonObject json = object(bytes);
        OwnerCodec.Stored owner = owner(json, ENTITY_OWNER);
        return new Entity(owner, state(json, owner), group(json));
    }

    public static Door decodeDoor(byte[] bytes) {
        JsonObject json = object(bytes);
        String key = text(json, "key");
        if (key == null) {
            throw new IllegalArgumentException("door without a key");
        }
        Long expiry = json.has("unlockExpiryMs") && !json.get("unlockExpiryMs").isJsonNull()
                ? number(json.get("unlockExpiryMs")).longValue() : null;
        double strength = json.has("strength") ? number(json.get("strength")).doubleValue() : 0.0;
        return new Door(key, strength, owner(json, DOOR_OWNER), expiry);
    }

    /** The key of a door record whose other fields may be unreadable, or null when even that is lost. */
    public static String salvageDoorKey(byte[] bytes) {
        try {
            return text(object(bytes), "key");
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The lock strength of an unreadable door record, or null when it is lost. */
    public static Double salvageDoorStrength(byte[] bytes) {
        try {
            return number(object(bytes).get("strength")).doubleValue();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The thief cooldowns of an unreadable container record, or none when they are lost too. */
    public static Map<UUID, String> salvageAccessMap(byte[] bytes) {
        try {
            return accessMap(object(bytes).get("accessMap"));
        } catch (RuntimeException e) {
            return new HashMap<>();
        }
    }

    public static byte[] encodeContainer(Container record) {
        JsonObject json = new JsonObject();
        putOwner(json, CONTAINER_OWNER, record.owner());
        json.addProperty("lockState", record.state().name());
        JsonObject access = new JsonObject();
        new TreeMap<>(record.accessMap()).forEach((thief, date) -> access.addProperty(thief.toString(), date));
        json.add("accessMap", access);
        putGroup(json, record.group());
        return bytes(json);
    }

    public static byte[] encodeEntity(Entity record) {
        JsonObject json = new JsonObject();
        putOwner(json, ENTITY_OWNER, record.owner());
        json.addProperty("lockState", record.state().name());
        putGroup(json, record.group());
        return bytes(json);
    }

    public static byte[] encodeDoor(Door record) {
        JsonObject json = new JsonObject();
        json.addProperty("key", record.key());
        json.addProperty("strength", record.strength());
        putOwner(json, DOOR_OWNER, record.owner());
        if (record.unlockExpiryMs() != null) {
            json.addProperty("unlockExpiryMs", record.unlockExpiryMs());
        }
        return bytes(json);
    }

    /**
     * The migration's rewrite: the original record with only its owner replaced and the marker added, so fields
     * this jar does not know about survive. A lock bound to a guild or faction stays bound to it: only the recorded
     * character changes, so no estate moves communal storage to the heir's group.
     */
    public static byte[] rewriteOwner(byte[] original, String ownerField, LockOwner owner) {
        JsonObject json = object(original);
        OwnerCodec.Stored stored = OwnerCodec.store(owner);
        json.addProperty(ownerField, stored.id().toString());
        json.addProperty(OWNER_KIND, stored.marker().name());
        return bytes(json);
    }

    static JsonObject object(byte[] bytes) {
        JsonElement element;
        try {
            element = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("not JSON", e);
        }
        if (!element.isJsonObject()) {
            throw new IllegalArgumentException("not a JSON object");
        }
        return element.getAsJsonObject();
    }

    private static OwnerCodec.Stored owner(JsonObject json, String field) {
        return OwnerCodec.parse(text(json, field), text(json, OWNER_KIND));
    }

    private static LockState state(JsonObject json, OwnerCodec.Stored owner) {
        String state = text(json, "lockState");
        if (state == null) {
            if (owner.owned()) {
                throw new IllegalArgumentException("owned lock without a state");
            }
            return LockState.DEFAULT;
        }
        return LockState.valueOf(state);
    }

    private static Map<UUID, String> accessMap(JsonElement element) {
        Map<UUID, String> map = new HashMap<>();
        if (element == null || element.isJsonNull()) {
            return map;
        }
        if (!element.isJsonObject()) {
            throw new IllegalArgumentException("accessMap is not an object");
        }
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
            map.put(UUID.fromString(entry.getKey()), string(entry.getValue()));
        }
        return map;
    }

    private static String text(JsonObject json, String field) {
        JsonElement element = json.get(field);
        return element == null || element.isJsonNull() ? null : string(element);
    }

    private static String string(JsonElement element) {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("expected a string: " + element);
        }
        return element.getAsString();
    }

    private static Number number(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("expected a number: " + element);
        }
        return element.getAsNumber();
    }

    /**
     * The group pass's rewrite: the original record with only its lock group replaced, so fields this jar does not
     * know about survive.
     */
    public static byte[] withGroup(byte[] original, String group) {
        JsonObject json = object(original);
        putGroup(json, group);
        return bytes(json);
    }

    // A missing, null or blank group means the lock follows the owner; anything else that is not text is unreadable.
    private static String group(JsonObject json) {
        JsonElement element = json.get(LOCK_GROUP);
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("lockGroup is not text: " + element);
        }
        String group = element.getAsString();
        if (group.isBlank()) {
            return null;
        }
        JsonElement founded = json.get(LOCK_GROUP_FOUNDED);
        return founded == null || founded.isJsonNull() ? group
                : LockGroups.faction(group, number(founded).longValue());
    }

    private static void putGroup(JsonObject json, String group) {
        if (group != null) {
            json.addProperty(LOCK_GROUP, LockGroups.factionId(group));
            json.remove(LOCK_GROUP_FOUNDED);
            Long founded = LockGroups.foundedAt(group);
            if (founded != null) {
                json.addProperty(LOCK_GROUP_FOUNDED, founded);
            }
        }
    }

    private static void putOwner(JsonObject json, String field, OwnerCodec.Stored owner) {
        if (owner.owned()) {
            json.addProperty(field, owner.id().toString());
            if (owner.marker() != null) {
                json.addProperty(OWNER_KIND, owner.marker().name());
            }
        }
    }

    private static byte[] bytes(JsonObject json) {
        return GSON.toJson(json).getBytes(StandardCharsets.UTF_8);
    }
}
