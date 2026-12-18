package org.Cry_Legende.sHTweaks.modules;

import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Relecture des objets enregistrés par Bukkit avant 1.20.5 (« ==: ItemMeta » avec un champ « internal »).
 * <p>
 * Paper 1.21.11 ne reprend plus de « internal » que les AttributeModifiers et le BlockEntityTag : les
 * tags racine posés par les plugins (AdvancedChest, tool-type de WildTools, bCashNote/bWithdrawXp de
 * SHWithdraw, voucher, luckyblock_type, ItemTagType...) sont jetés et l'objet perd sa fonction, dans
 * AdvancedChests, SHInventoryPages, ChestShop, SHAuctions et les configs. On prend la place de l'alias
 * « ItemMeta » pour déplacer ces tags dans « custom », que Paper relit dans minecraft:custom_data,
 * puis on délègue à la désérialisation de Paper.
 */
public final class LegacyItemMeta implements ConfigurationSerializable {

    // Tags vanilla de 1.20.2 : Paper les relit (ou les ignorait déjà), ils restent dans « internal »
    private static final Set<String> VANILLA = Set.of(
        "display", "Enchantments", "StoredEnchantments", "HideFlags", "Damage", "Unbreakable", "CanDestroy",
        "CanPlaceOn", "CustomModelData", "RepairCost", "AttributeModifiers", "BlockEntityTag", "BlockStateTag",
        "EntityTag", "Potion", "CustomPotionEffects", "CustomPotionColor", "SkullOwner", "Fireworks", "Explosion",
        "pages", "filtered_pages", "title", "filtered_title", "author", "generation", "resolved", "map",
        "map_scale_direction", "map_to_lock", "Decorations", "LodestonePos", "LodestoneDimension",
        "LodestoneTracked", "Charged", "ChargedProjectiles", "Items", "DebugProperty", "Recipes", "Trim",
        "instrument", "BucketVariantTag", "Variant", "Age", "Health", "NoAI", "Silent", "NoGravity", "Glowing",
        "Invulnerable", "HuntingCooldown", "Effects", "effects");

    // Clés que Paper écrit lui-même dans « internal » depuis 1.20.5 (serializeInternal des CraftMeta*)
    private static final Set<String> PAPER = Set.of(
        "block-entity-tag", "block-entity-components", "bucket-entity-tag", "entity-tag");

    private static final AtomicInteger REPAIRED = new AtomicInteger();
    private static Class<? extends ConfigurationSerializable> paperClass;
    private static Method paperDeserialize;

    private LegacyItemMeta() {
    }

    @SuppressWarnings("unchecked")
    public static void install() throws ReflectiveOperationException {
        paperClass = (Class<? extends ConfigurationSerializable>) Class.forName("org.bukkit.craftbukkit.inventory.SerializableMeta");
        paperDeserialize = paperClass.getMethod("deserialize", Map.class);
        ConfigurationSerialization.registerClass(LegacyItemMeta.class, "ItemMeta");
    }

    public static void uninstall() {
        if (paperClass != null) {
            ConfigurationSerialization.registerClass(paperClass, "ItemMeta");
        }
    }

    public static int repaired() {
        return REPAIRED.get();
    }

    public static ItemMeta deserialize(Map<String, Object> map) throws Throwable {
        Map<String, Object> args = map;
        if (map.get("internal") instanceof String internal && !map.containsKey("custom")) {
            try {
                String[] parts = split(internal);
                if (parts[1] != null) {
                    args = new LinkedHashMap<>(map);
                    if (parts[0] == null) {
                        args.remove("internal");
                    } else {
                        args.put("internal", parts[0]);
                    }
                    args.put("custom", parts[1]);
                    REPAIRED.incrementAndGet();
                }
            } catch (IOException | RuntimeException unreadable) {
                // NBT illisible : Paper le traite comme avant
            }
        }
        try {
            return (ItemMeta) paperDeserialize.invoke(null, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /**
     * Sépare les entrées racine du compound : [tags vanilla, tags des plugins], chacun en NBT gzip
     * base64, ou null s'il est vide.
     */
    private static String[] split(String encoded) throws IOException {
        byte[] nbt;
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))) {
            nbt = in.readAllBytes();
        }
        ByteBuffer buf = ByteBuffer.wrap(nbt);
        if (buf.get() != 10) {
            throw new IOException("la racine n'est pas un compound");
        }
        skipString(buf);
        ByteArrayOutputStream kept = new ByteArrayOutputStream();
        ByteArrayOutputStream moved = new ByteArrayOutputStream();
        while (true) {
            int start = buf.position();
            byte type = buf.get();
            if (type == 0) {
                break;
            }
            String name = readString(nbt, buf);
            skipPayload(buf, type);
            ByteArrayOutputStream target = VANILLA.contains(name) || PAPER.contains(name) ? kept : moved;
            target.write(nbt, start, buf.position() - start);
        }
        return new String[]{encode(kept), encode(moved)};
    }

    private static String encode(ByteArrayOutputStream entries) throws IOException {
        if (entries.size() == 0) {
            return null;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream gz = new GZIPOutputStream(out)) {
            gz.write(new byte[]{10, 0, 0});
            entries.writeTo(gz);
            gz.write(0);
        }
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static String readString(byte[] nbt, ByteBuffer buf) throws IOException {
        int start = buf.position();
        String value = new DataInputStream(new ByteArrayInputStream(nbt, start, nbt.length - start)).readUTF();
        skipString(buf);
        return value;
    }

    private static void skipString(ByteBuffer buf) {
        int length = Short.toUnsignedInt(buf.getShort());
        buf.position(buf.position() + length);
    }

    private static void skipPayload(ByteBuffer buf, byte type) throws IOException {
        switch (type) {
            case 1 -> buf.position(buf.position() + 1);
            case 2 -> buf.position(buf.position() + 2);
            case 3, 5 -> buf.position(buf.position() + 4);
            case 4, 6 -> buf.position(buf.position() + 8);
            case 7 -> {
                int length = buf.getInt();
                buf.position(buf.position() + length);
            }
            case 8 -> skipString(buf);
            case 9 -> {
                byte inner = buf.get();
                int count = buf.getInt();
                for (int i = 0; i < count; i++) {
                    skipPayload(buf, inner);
                }
            }
            case 10 -> {
                while (true) {
                    byte inner = buf.get();
                    if (inner == 0) {
                        break;
                    }
                    skipString(buf);
                    skipPayload(buf, inner);
                }
            }
            case 11 -> {
                int count = buf.getInt();
                buf.position(buf.position() + 4 * count);
            }
            case 12 -> {
                int count = buf.getInt();
                buf.position(buf.position() + 8 * count);
            }
            default -> throw new IOException("type NBT inconnu : " + type);
        }
    }

    @Override
    public Map<String, Object> serialize() {
        throw new UnsupportedOperationException("sert uniquement à la désérialisation");
    }
}
