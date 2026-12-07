package evo2restore;

import evo2restore.util.Json5;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gives Thaumaturge aspects to the metals and gems it knows nothing about, and to items whose only aspects came from
 * a tool left in the crafting grid.
 *
 * Thaumaturge only declares vanilla materials. Every other material reaches the aspect calculator through recipes it
 * ignores (machines) or through nugget, ingot and block recipes that only feed each other, so none of its forms gets
 * aspects. Each material here declares its ingot or gem aspects. Every form follows the ratios Thaumaturge uses for
 * iron, gold and copper, and dusts follow Thaumcraft 6 at one perditio more than the ingot.
 */
final class BaseAspects {
    static final String DATAPACK = "datapacks/evo2-thaumaturge-aspects/";
    static final String BASE_ASPECTS = DATAPACK + "data/thaumaturge/data_maps/item/base_aspects.json";

    enum Form { METAL, GEM, DUST }

    /** A material and the aspects of one ingot or gem. Amounts alternate with aspect names. */
    record Material(String name, Form form, Map<String, Integer> aspects) {
        static Material metal(String name, Object... aspects) {
            return new Material(name, Form.METAL, aspectMap(aspects));
        }

        static Material gem(String name, Object... aspects) {
            return new Material(name, Form.GEM, aspectMap(aspects));
        }

        /** A material Thaumaturge already declares, of which only the dust is missing. */
        static Material dust(String name, Object... aspects) {
            return new Material(name, Form.DUST, aspectMap(aspects));
        }
    }

    /**
     * Thaumcraft 6.1's ConfigAspects values where it lists the material, which Thaumaturge's own iron, gold and copper
     * match. Otherwise GregTech 5 Unofficial's material aspects, scaled from its metallum 2 plus 1 to metallum 10 plus
     * 5. Signalum, lumium and Mekanism's refined metals have neither and take the aspects of what they are made of.
     */
    static final List<Material> MATERIALS = List.of(
            Material.metal("tin", "metallum", 10, "vitreus", 5),
            Material.metal("silver", "metallum", 10, "desiderium", 5),
            Material.metal("lead", "metallum", 10, "ordo", 5),
            Material.metal("bronze", "metallum", 10, "instrumentum", 5),
            Material.metal("steel", "metallum", 15, "ordo", 5),
            Material.metal("uranium", "metallum", 10, "mortuus", 5, "potentia", 10),
            Material.metal("plutonium", "metallum", 10, "mortuus", 5, "potentia", 15),
            Material.metal("nickel", "metallum", 10, "ignis", 5),
            Material.metal("aluminum", "metallum", 10, "volatus", 5),
            Material.metal("zinc", "metallum", 10, "victus", 5),
            Material.metal("osmium", "metallum", 10, "machina", 5, "desiderium", 5),
            Material.metal("platinum", "metallum", 10, "desiderium", 5),
            Material.metal("titanium", "metallum", 10, "praemunio", 5),
            Material.metal("tungsten", "metallum", 15, "praemunio", 5),
            Material.metal("cobalt", "metallum", 10, "instrumentum", 5),
            Material.metal("iridium", "metallum", 10, "machina", 5),
            Material.metal("chromium", "metallum", 10, "machina", 5),
            Material.metal("antimony", "metallum", 10, "aqua", 5),
            Material.metal("invar", "metallum", 10, "gelum", 5),
            Material.metal("electrum", "metallum", 10, "desiderium", 5),
            Material.metal("constantan", "metallum", 10, "permutatio", 5, "ignis", 5),
            Material.metal("enderium", "metallum", 10, "alienis", 5),
            Material.metal("stainless_steel", "metallum", 15, "machina", 5, "ignis", 5),
            Material.metal("signalum", "metallum", 10, "permutatio", 5, "potentia", 10),
            Material.metal("lumium", "metallum", 10, "vitreus", 5, "lux", 10),
            Material.metal("refined_glowstone", "metallum", 10, "lux", 10, "sensus", 5),
            Material.metal("refined_obsidian", "metallum", 10, "tenebrae", 5, "praemunio", 10),
            Material.gem("ruby", "vitreus", 10, "desiderium", 10),
            Material.gem("sapphire", "vitreus", 10, "desiderium", 10),
            Material.gem("apatite", "vitreus", 5, "herba", 10),
            Material.gem("sulfur", "ignis", 10),
            Material.gem("cinnabar", "metallum", 10, "mortuus", 5, "alkimia", 5),
            Material.dust("iron", "metallum", 15),
            Material.dust("gold", "metallum", 10, "desiderium", 10),
            Material.dust("copper", "metallum", 10, "permutatio", 5),
            Material.dust("netherite", "metallum", 20, "ignis", 10, "tenebrae", 5),
            Material.dust("diamond", "vitreus", 15, "desiderium", 15),
            Material.dust("emerald", "vitreus", 15, "desiderium", 10),
            Material.dust("lapis", "sensus", 5),
            Material.dust("quartz", "vitreus", 5));

    /**
     * Mystical Agriculture's essences come from its infusion altar, which Thaumaturge does not read, and from tiering
     * recipes around an infusion crystal that stays in the grid. Each tier takes 4 of the one below, worth 3 times as
     * much after Thaumaturge's 0.75 crafting loss. The tiers are declared because their uncraft and block recipes form
     * cycles that leave the higher ones empty, depending on the order Thaumaturge visits them in.
     */
    static final List<String> ESSENCE_TIERS = List.of(
            "mysticalagriculture:inferium_essence", "mysticalagriculture:prudentium_essence",
            "mysticalagriculture:tertium_essence", "mysticalagriculture:imperium_essence",
            "mysticalagriculture:supremium_essence", "mysticalagradditions:insanium_essence");
    static final int ESSENCE_BASE = 2;

    private BaseAspects() {}

    static void plan(Plan plan) throws IOException {
        plan.writeText(DATAPACK + "pack.mcmeta", """
                {
                  "pack": {
                    "description": "Thaumaturge aspects for modded materials (Thaumaturge restore installer)",
                    "min_format": [101, 0],
                    "max_format": [101, 2147483647]
                  }
                }
                """, "datapack for the aspects below");
        Map<String, Object> file = new LinkedHashMap<>();
        Map<String, Object> values = entries(MATERIALS);
        int amount = ESSENCE_BASE;
        for (String essence : ESSENCE_TIERS) {
            values.put(essence, list(aspectMap(new Object[] {"herba", amount, "praecantatio", amount})));
            amount *= 3;
        }
        file.put("values", values);
        plan.writeText(BASE_ASPECTS, Json5.writeJson(file) + "\n",
                "aspects for modded metals and gems, metal and gem dusts, and Mystical Agriculture essence");
    }

    /** The base aspect entries for every form of {@code materials}, keyed by item tag. */
    static Map<String, Object> entries(List<Material> materials) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Material m : materials) {
            Map<String, Integer> unit = m.aspects();
            values.put("#c:dusts/" + m.name(), list(plus(unit, "perditio", 1)));
            if (m.form() == Form.DUST) continue;
            values.put("#c:" + (m.form() == Form.METAL ? "ingots/" : "gems/") + m.name(), list(unit));
            values.put("#c:ores/" + m.name(), list(plus(unit, "terra", 5)));
            values.put("#c:raw_materials/" + m.name(), list(plus(unit, "terra", 2)));
            values.put("#c:storage_blocks/" + m.name(), list(plus(times(unit, 3), "ordo", 5)));
            values.put("#c:storage_blocks/raw_" + m.name(), list(plus(times(unit, 3), "terra", 6)));
            if (m.form() == Form.METAL) values.put("#c:nuggets/" + m.name(), list(nugget(unit)));
        }
        return values;
    }

    /** One of each aspect a unit has at least 10 of, as Thaumaturge declares iron, gold and copper nuggets. */
    static Map<String, Integer> nugget(Map<String, Integer> unit) {
        Map<String, Integer> out = new LinkedHashMap<>();
        unit.forEach((aspect, amount) -> {
            if (amount >= 10) out.put(aspect, 1);
        });
        if (out.isEmpty()) out.put(unit.keySet().iterator().next(), 1);
        return out;
    }

    private static Map<String, Integer> aspectMap(Object[] pairs) {
        if (pairs.length == 0 || pairs.length % 2 != 0) throw new IllegalArgumentException("aspect, amount pairs");
        Map<String, Integer> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], (Integer) pairs[i + 1]);
        return out;
    }

    private static Map<String, Integer> plus(Map<String, Integer> unit, String aspect, int amount) {
        Map<String, Integer> out = new LinkedHashMap<>(unit);
        out.merge(aspect, amount, Integer::sum);
        return out;
    }

    private static Map<String, Integer> times(Map<String, Integer> unit, int factor) {
        Map<String, Integer> out = new LinkedHashMap<>();
        unit.forEach((aspect, amount) -> out.put(aspect, amount * factor));
        return out;
    }

    private static List<Object> list(Map<String, Integer> aspects) {
        List<Object> out = new ArrayList<>();
        aspects.forEach((aspect, amount) -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("aspect", Json5.Str.of("thaumaturge:" + aspect));
            entry.put("amount", new Json5.Num(Integer.toString(amount)));
            out.add(entry);
        });
        return out;
    }
}
