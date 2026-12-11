package dev.scythes;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.SmithingInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.inventory.recipe.CraftingBookCategory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Scythes for Paper 26.2 — the whole plugin in one file. */
public final class ScythesPlugin extends JavaPlugin implements Listener {

    private Items items;
    private final Map<NamespacedKey, Tier> recipeKeys = new LinkedHashMap<>();
    private PackHost packHost;

    @Override
    public void onEnable() {
        FileConfiguration c = getConfig();
        c.addDefault("resource-pack.send-to-players", true);
        c.addDefault("resource-pack.mode", "self-host");
        c.addDefault("resource-pack.public-host", "");
        c.addDefault("resource-pack.port", 8163);
        c.addDefault("resource-pack.bind-address", "0.0.0.0");
        c.addDefault("resource-pack.url", "");
        c.addDefault("resource-pack.required", false);
        c.addDefault("resource-pack.prompt", "This server uses a small resource pack for scythe textures.");
        c.options().copyDefaults(true);
        saveConfig();

        items = new Items(this);
        registerRecipes();

        var pm = getServer().getPluginManager();
        pm.registerEvents(this, this);
        pm.registerEvents(new Combat(this, items), this);
        pm.registerEvents(new Harvest(items), this);

        packHost = new PackHost(this);
        packHost.enable();

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.discoverRecipes(recipeKeys.keySet());
            items.refreshInventory(p);
        }
    }

    @Override
    public void onDisable() {
        if (packHost != null) packHost.disable();
        for (NamespacedKey key : recipeKeys.keySet()) Bukkit.removeRecipe(key);
        recipeKeys.clear();
    }

    // ===================== Recipes =====================

    private void registerRecipes() {
        for (Tier tier : Tier.values()) {
            NamespacedKey key = new NamespacedKey(this, tier.id + "_scythe");
            Bukkit.removeRecipe(key);

            ShapedRecipe r = new ShapedRecipe(key, items.create(tier));
            r.setGroup("scythes");
            r.setCategory(CraftingBookCategory.EQUIPMENT);

            if (tier == Tier.NETHERITE) {
                r.shape("DND", " B ", "B  ");
                r.setIngredient('D', new RecipeChoice.MaterialChoice(Material.DIAMOND));
                r.setIngredient('N', new RecipeChoice.MaterialChoice(Material.NETHERITE_INGOT));
                r.setIngredient('B', new RecipeChoice.MaterialChoice(Material.BLAZE_ROD));
            } else {
                r.shape("MMM", " S ", "S  ");
                r.setIngredient('S', new RecipeChoice.MaterialChoice(Material.STICK));
                r.setIngredient('M', switch (tier) {
                    case WOODEN -> new RecipeChoice.MaterialChoice(Tag.PLANKS);
                    case STONE -> new RecipeChoice.MaterialChoice(
                            Material.COBBLESTONE, Material.BLACKSTONE, Material.COBBLED_DEEPSLATE);
                    case IRON -> new RecipeChoice.MaterialChoice(Material.IRON_INGOT);
                    case GOLDEN -> new RecipeChoice.MaterialChoice(Material.GOLD_INGOT);
                    case DIAMOND -> new RecipeChoice.MaterialChoice(Material.DIAMOND);
                    default -> throw new IllegalStateException("Unhandled tier " + tier);
                });
            }

            if (Bukkit.addRecipe(r)) recipeKeys.put(key, tier);
            else getLogger().warning("Could not register recipe " + key);
        }
    }

    // ===================== Safety =====================

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        p.discoverRecipes(recipeKeys.keySet());
        items.refreshInventory(p);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        for (ItemStack s : inv.getMatrix()) {
            if (items.tierOf(s) != null) {
                inv.setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareSmithing(PrepareSmithingEvent event) {
        SmithingInventory inv = event.getInventory();
        ItemStack base = inv.getInputEquipment();
        Tier tier = items.tierOf(base);
        if (tier == null) return;
        ItemStack template = inv.getInputTemplate();
        ItemStack mineral = inv.getInputMineral();
        boolean ok = tier == Tier.DIAMOND
                && template != null && template.getType() == Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE
                && mineral != null && mineral.getType() == Material.NETHERITE_INGOT;
        event.setResult(ok ? items.upgrade(base, Tier.NETHERITE) : null);
    }

    // ===================== Tiers =====================

    enum Trigger { CROP_BREAK, MELEE_HIT, KILL }

    enum Tier {
        WOODEN("wooden", "Wooden Scythe", Material.WOODEN_HOE, 5.0, 1.2, 70, Trigger.CROP_BREAK, 1.00, 1_000L,
                0xC8A86B, "Harvester",
                List.of("Breaking a fully grown crop also reaps", "mature crops around it (3x3).",
                        "Sneak to disable. Cooldown: 1s"),
                new int[]{0x3B2A14, 0xB08F55, 0x7E6235, 0xD8BE8A, 0x684E1E, 0x9C7A3C, 0x28200A}),
        STONE("stone", "Stone Scythe", Material.STONE_HOE, 6.0, 1.2, 150, Trigger.MELEE_HIT, 0.15, 6_000L,
                0xA8A8A8, "Crushing Blow",
                List.of("15% on a charged hit: Slowness I (2s).", "Cooldown: 6s"),
                new int[]{0x2B2B2B, 0x8F8F8F, 0x626262, 0xC4C4C4, 0x684E1E, 0x9C7A3C, 0x28200A}),
        IRON("iron", "Iron Scythe", Material.IRON_HOE, 7.0, 1.1, 300, Trigger.MELEE_HIT, 0.20, 6_000L,
                0xE6E6E6, "Reaping Arc",
                List.of("20% on a charged hit: 30% of the damage", "sweeps into up to 2 nearby enemies.",
                        "Cooldown: 6s"),
                new int[]{0x3C3C3C, 0xD8D8D8, 0xA4A4A4, 0xFFFFFF, 0x684E1E, 0x9C7A3C, 0x28200A}),
        GOLDEN("golden", "Golden Scythe", Material.GOLDEN_HOE, 5.0, 1.4, 45, Trigger.KILL, 0.30, 4_000L,
                0xF6D33C, "Midas Harvest",
                List.of("30% on a kill: +3-6 bonus experience.", "Cooldown: 4s"),
                new int[]{0x6B4A05, 0xF6D33C, 0xD0A21A, 0xFFF6B0, 0x684E1E, 0x9C7A3C, 0x28200A}),
        DIAMOND("diamond", "Diamond Scythe", Material.DIAMOND_HOE, 8.0, 1.0, 1700, Trigger.MELEE_HIT, 0.12, 12_000L,
                0x4EE6D3, "Soul Siphon",
                List.of("12% on a charged hit while hurt:", "restore 1 heart. Cooldown: 12s"),
                new int[]{0x0F4A44, 0x4EE6D3, 0x24A99A, 0xDFFFFA, 0x684E1E, 0x9C7A3C, 0x28200A}),
        NETHERITE("netherite", "Netherite Scythe", Material.NETHERITE_HOE, 9.0, 1.0, 2200, Trigger.MELEE_HIT, 0.15, 10_000L,
                0xB48EAD, "Reaper's Mark",
                List.of("15% on a charged hit: +2 damage", "and Wither I (3s). Cooldown: 10s"),
                new int[]{0x161214, 0x4F4247, 0x332A2E, 0x9E8791, 0xC66A00, 0xFFD24A, 0x5A2A00});

        final String id, displayName, passiveName;
        final Material base;
        final double damage, speed, chance;
        final int durability;
        final Trigger trigger;
        final long cooldownMs;
        final TextColor color;
        final List<String> lore;
        final int[] palette;

        Tier(String id, String displayName, Material base, double damage, double speed, int durability,
             Trigger trigger, double chance, long cooldownMs, int color, String passiveName,
             List<String> lore, int[] palette) {
            this.id = id; this.displayName = displayName; this.base = base;
            this.damage = damage; this.speed = speed; this.durability = durability;
            this.trigger = trigger; this.chance = chance; this.cooldownMs = cooldownMs;
            this.color = TextColor.color(color); this.passiveName = passiveName;
            this.lore = lore; this.palette = palette;
        }

        String modelKey() { return "scythes:" + id; }

        static Tier fromId(String raw) {
            for (Tier t : values()) if (t.id.equals(raw.toLowerCase(Locale.ROOT))) return t;
            return null;
        }
    }

    // ===================== Items =====================

    static final class Items {
        static final int ITEM_VERSION = 1;
        private static final NamespacedKey BASE_DAMAGE = NamespacedKey.minecraft("base_attack_damage");
        private static final NamespacedKey BASE_SPEED = NamespacedKey.minecraft("base_attack_speed");

        private final NamespacedKey tierKey;
        private final NamespacedKey versionKey;

        Items(JavaPlugin plugin) {
            tierKey = new NamespacedKey(plugin, "tier");
            versionKey = new NamespacedKey(plugin, "item_version");
        }

        ItemStack create(Tier tier) {
            ItemStack item = new ItemStack(tier.base);
            ItemMeta meta = item.getItemMeta();
            apply(meta, tier);
            item.setItemMeta(meta);
            return item;
        }

        Tier tierOf(ItemStack item) {
            if (item == null || item.getType().isAir() || !item.hasItemMeta()) return null;
            String raw = item.getItemMeta().getPersistentDataContainer().get(tierKey, PersistentDataType.STRING);
            if (raw == null) return null;
            Tier tier = Tier.fromId(raw);
            return (tier != null && tier.base == item.getType()) ? tier : null;
        }

        ItemStack upgrade(ItemStack source, Tier target) {
            ItemMeta meta = source.getItemMeta();
            apply(meta, target);
            ItemStack result = new ItemStack(target.base);
            result.setItemMeta(meta);
            return result;
        }

        void refreshInventory(Player player) {
            PlayerInventory inv = player.getInventory();
            for (int slot = 0; slot < inv.getSize(); slot++) {
                ItemStack item = inv.getItem(slot);
                Tier tier = tierOf(item);
                if (tier == null) continue;
                ItemMeta meta = item.getItemMeta();
                Integer v = meta.getPersistentDataContainer().get(versionKey, PersistentDataType.INTEGER);
                if (v != null && v >= ITEM_VERSION) continue;
                apply(meta, tier);
                item.setItemMeta(meta);
                inv.setItem(slot, item);
            }
        }

        private void apply(ItemMeta meta, Tier tier) {
            meta.itemName(Component.text(tier.displayName, tier.color));
            List<Component> lore = new ArrayList<>();
            lore.add(line("Passive: " + tier.passiveName, NamedTextColor.GOLD));
            for (String s : tier.lore) lore.add(line(s, NamedTextColor.GRAY));
            meta.lore(lore);

            meta.setAttributeModifiers(null);
            meta.addAttributeModifier(Attribute.ATTACK_DAMAGE, new AttributeModifier(BASE_DAMAGE,
                    tier.damage - 1.0, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND));
            meta.addAttributeModifier(Attribute.ATTACK_SPEED, new AttributeModifier(BASE_SPEED,
                    tier.speed - 4.0, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND));

            if (meta instanceof Damageable d) {
                d.setMaxDamage(tier.durability);
                if (d.hasDamage() && d.getDamage() >= tier.durability) d.setDamage(tier.durability - 1);
            }

            CustomModelDataComponent cmd = meta.getCustomModelDataComponent();
            cmd.setStrings(List.of(tier.modelKey()));
            meta.setCustomModelDataComponent(cmd);

            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            pdc.set(tierKey, PersistentDataType.STRING, tier.id);
            pdc.set(versionKey, PersistentDataType.INTEGER, ITEM_VERSION);
        }

        private static Component line(String text, TextColor color) {
            return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
        }
    }

    // ===================== Cooldowns =====================

    static final class Cooldowns {
        private final Map<UUID, Long> until = new HashMap<>();

        boolean active(UUID id) {
            Long end = until.get(id);
            if (end == null) return false;
            if (System.currentTimeMillis() >= end) { until.remove(id); return false; }
            return true;
        }

        void start(UUID id, long ms) { until.put(id, System.currentTimeMillis() + ms); }

        void clear(UUID id) { until.remove(id); }
    }

    // ===================== Combat passives =====================

    static final class Combat implements Listener {
        private final JavaPlugin plugin;
        private final Items items;
        private final Cooldowns combatCd = new Cooldowns();
        private final Cooldowns killCd = new Cooldowns();
        private boolean applyingArc;

        Combat(JavaPlugin plugin, Items items) {
            this.plugin = plugin;
            this.items = items;
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void onHit(EntityDamageByEntityEvent event) {
            if (applyingArc) return;
            if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
            if (!(event.getDamager() instanceof Player player)) return;
            if (!(event.getEntity() instanceof LivingEntity target) || target instanceof ArmorStand) return;

            Tier tier = items.tierOf(player.getInventory().getItemInMainHand());
            if (tier == null || tier.trigger != Trigger.MELEE_HIT) return;
            if (!fullyCharged(player, event.getDamage())) return;
            if (tier == Tier.DIAMOND && player.getHealth() >= maxHealth(player)) return;

            UUID id = player.getUniqueId();
            if (combatCd.active(id)) return;
            if (ThreadLocalRandom.current().nextDouble() >= tier.chance) return;
            combatCd.start(id, tier.cooldownMs);

            switch (tier) {
                case STONE -> {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 0, false, true, true));
                    fx(target, Particle.CRIT, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.7f);
                }
                case IRON -> reapingArc(player, target, event.getDamage() * 0.30);
                case DIAMOND -> {
                    player.setHealth(Math.min(maxHealth(player), player.getHealth() + 2.0));
                    fx(player, Particle.SOUL, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f);
                }
                case NETHERITE -> {
                    event.setDamage(event.getDamage() + 2.0);
                    target.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 60, 0, false, true, true));
                    fx(target, Particle.SMOKE, Sound.ENTITY_WITHER_SHOOT, 1.4f);
                }
                default -> { }
            }
        }

        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void onKill(EntityDeathEvent event) {
            LivingEntity dead = event.getEntity();
            if (dead instanceof Player) return;
            Player killer = dead.getKiller();
            if (killer == null || event.getDroppedExp() <= 0) return;
            if (items.tierOf(killer.getInventory().getItemInMainHand()) != Tier.GOLDEN) return;
            UUID id = killer.getUniqueId();
            if (killCd.active(id) || ThreadLocalRandom.current().nextDouble() >= Tier.GOLDEN.chance) return;
            killCd.start(id, Tier.GOLDEN.cooldownMs);
            event.setDroppedExp(event.getDroppedExp() + 3 + ThreadLocalRandom.current().nextInt(4));
            dead.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, center(dead), 10, 0.3, 0.4, 0.3, 0.0);
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            combatCd.clear(event.getPlayer().getUniqueId());
            killCd.clear(event.getPlayer().getUniqueId());
        }

        private void reapingArc(Player player, LivingEntity primary, double dmg) {
            Location origin = primary.getLocation();
            UUID primaryId = primary.getUniqueId();
            boolean pvp = primary instanceof Player;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline() || player.isDead()) return;
                World world = origin.getWorld();
                if (world == null || !world.equals(player.getWorld())) return;

                List<LivingEntity> victims = new ArrayList<>(2);
                for (Entity e : world.getNearbyEntities(origin, 2.5, 1.5, 2.5)) {
                    if (victims.size() >= 2) break;
                    if (!(e instanceof LivingEntity le) || e instanceof ArmorStand) continue;
                    if (e.getUniqueId().equals(primaryId) || e.equals(player) || le.isDead() || !le.isValid()) continue;
                    if (!(e instanceof Enemy) && !(pvp && e instanceof Player)) continue;
                    if (e instanceof Tameable t && t.getOwner() != null
                            && t.getOwner().getUniqueId().equals(player.getUniqueId())) continue;
                    victims.add(le);
                }
                if (victims.isEmpty()) return;

                applyingArc = true;
                try {
                    for (LivingEntity v : victims) v.damage(dmg, player);
                } finally {
                    applyingArc = false;
                }
                world.spawnParticle(Particle.SWEEP_ATTACK, origin.clone().add(0, 1, 0), 3, 0.6, 0.2, 0.6, 0.0);
                world.playSound(origin, Sound.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.PLAYERS, 0.9f, 0.8f);
            });
        }

        private static boolean fullyCharged(Player p, double raw) {
            AttributeInstance a = p.getAttribute(Attribute.ATTACK_DAMAGE);
            return a == null || raw >= a.getValue() * 0.9;
        }

        private static double maxHealth(Player p) {
            AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
            return a != null ? a.getValue() : 20.0;
        }

        private static Location center(LivingEntity e) {
            return e.getLocation().add(0, e.getHeight() / 2.0, 0);
        }

        private static void fx(LivingEntity e, Particle particle, Sound sound, float pitch) {
            Location loc = center(e);
            e.getWorld().spawnParticle(particle, loc, 12, 0.3, 0.4, 0.3, 0.05);
            e.getWorld().playSound(loc, sound, SoundCategory.PLAYERS, 0.6f, pitch);
        }
    }

    // ===================== Wooden passive: Harvester =====================

    static final class Harvest implements Listener {
        private final Items items;
        private final Cooldowns cd = new Cooldowns();
        private final Set<UUID> harvesting = new HashSet<>();

        Harvest(Items items) { this.items = items; }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void onBreak(BlockBreakEvent event) {
            Player p = event.getPlayer();
            UUID id = p.getUniqueId();
            if (harvesting.contains(id) || p.isSneaking()) return;
            if (items.tierOf(p.getInventory().getItemInMainHand()) != Tier.WOODEN) return;
            Block origin = event.getBlock();
            if (!mature(origin) || cd.active(id)) return;

            int count = 0;
            harvesting.add(id);
            try {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dz == 0) continue;
                        Block b = origin.getRelative(dx, 0, dz);
                        if (mature(b) && p.breakBlock(b)) count++;
                    }
                }
            } finally {
                harvesting.remove(id);
            }
            if (count > 0) {
                cd.start(id, Tier.WOODEN.cooldownMs);
                p.damageItemStack(EquipmentSlot.HAND, 1);
            }
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            cd.clear(event.getPlayer().getUniqueId());
            harvesting.remove(event.getPlayer().getUniqueId());
        }

        private static boolean mature(Block b) {
            Material t = b.getType();
            if (t == Material.MELON_STEM || t == Material.PUMPKIN_STEM) return false;
            if (!Tag.CROPS.isTagged(t) && t != Material.NETHER_WART) return false;
            BlockData d = b.getBlockData();
            return d instanceof Ageable a && a.getAge() >= a.getMaximumAge();
        }
    }

    // ===================== Resource pack (textures) =====================

    static final class PackHost implements Listener {
        private static final UUID PACK_ID =
                UUID.nameUUIDFromBytes("scythes:resource-pack".getBytes(StandardCharsets.UTF_8));
        private static final long FIXED_TIME = 1_704_067_200_000L;

        private static final String[] SPRITE = {
                "........oooo....",
                ".....oooBBBBo...",
                "...ooBBBBbbbHk..",
                "..oBBbbLLLoHHk..",
                ".oBbbLoo..hHk...",
                ".oBbLo...hHk....",
                "oBbLo...hHk.....",
                "obLo...hHk......",
                "oLo...hHk.......",
                "oo...hHk........",
                "o...hHk.........",
                "...hHk..........",
                "..hHk...........",
                ".hHk............",
                "hHk.............",
                "kk.............."
        };

        private final JavaPlugin plugin;
        private volatile byte[] zip;
        private String sha1;
        private URI uri;
        private HttpServer server;
        private ExecutorService executor;

        PackHost(JavaPlugin plugin) { this.plugin = plugin; }

        void enable() {
            try {
                zip = buildZip();
                sha1 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(zip));
                Path out = plugin.getDataFolder().toPath().resolve("Scythes-ResourcePack.zip");
                Files.createDirectories(out.getParent());
                Files.write(out, zip);
                plugin.getLogger().info("Resource pack written to " + out + " (SHA-1 " + sha1 + ")");
            } catch (Exception ex) {
                plugin.getLogger().log(Level.WARNING, "Could not generate the scythe resource pack", ex);
                return;
            }

            FileConfiguration c = plugin.getConfig();
            if (!c.getBoolean("resource-pack.send-to-players")) return;
            String link;
            if (c.getString("resource-pack.mode", "self-host").trim().equalsIgnoreCase("url")) {
                link = c.getString("resource-pack.url", "").trim();
                if (link.isEmpty()) {
                    plugin.getLogger().warning("resource-pack.mode is 'url' but resource-pack.url is empty.");
                    return;
                }
            } else {
                String host = c.getString("resource-pack.public-host", "").trim();
                if (host.isEmpty()) {
                    plugin.getLogger().warning("Set resource-pack.public-host in plugins/Scythes/config.yml "
                            + "to auto-send scythe textures (or share Scythes-ResourcePack.zip yourself).");
                    return;
                }
                int port = c.getInt("resource-pack.port");
                if (!startServer(c.getString("resource-pack.bind-address", "0.0.0.0").trim(), port)) return;
                link = "http://" + host + ":" + port + "/scythes-" + sha1.substring(0, 12) + ".zip";
            }
            try {
                uri = URI.create(link);
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("Invalid resource pack URL: " + link);
                return;
            }
            Bukkit.getPluginManager().registerEvents(this, plugin);
            for (Player p : Bukkit.getOnlinePlayers()) send(p);
        }

        void disable() {
            if (server != null) server.stop(0);
            if (executor != null) executor.shutdownNow();
        }

        @EventHandler
        public void onJoin(PlayerJoinEvent event) {
            Player p = event.getPlayer();
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) send(p); }, 20L);
        }

        private void send(Player p) {
            FileConfiguration c = plugin.getConfig();
            p.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                    .packs(ResourcePackInfo.resourcePackInfo(PACK_ID, uri, sha1))
                    .required(c.getBoolean("resource-pack.required"))
                    .prompt(Component.text(c.getString("resource-pack.prompt", "Scythe textures")))
                    .build());
        }

        private boolean startServer(String bind, int port) {
            try {
                server = HttpServer.create(new InetSocketAddress(bind, port), 0);
                executor = Executors.newFixedThreadPool(2, r -> {
                    Thread t = new Thread(r, "Scythes-PackServer");
                    t.setDaemon(true);
                    return t;
                });
                server.setExecutor(executor);
                server.createContext("/", this::handle);
                server.start();
                plugin.getLogger().info("Serving scythe resource pack on " + bind + ":" + port);
                return true;
            } catch (IOException | RuntimeException ex) {
                plugin.getLogger().log(Level.WARNING, "Could not start the pack web server on port " + port, ex);
                return false;
            }
        }

        private void handle(HttpExchange ex) throws IOException {
            try {
                String path = ex.getRequestURI().getPath();
                String method = ex.getRequestMethod();
                boolean get = method.equals("GET");
                if (!(get || method.equals("HEAD")) || !path.startsWith("/scythes-") || !path.endsWith(".zip")) {
                    ex.sendResponseHeaders(404, -1);
                    return;
                }
                byte[] body = zip;
                ex.getResponseHeaders().set("Content-Type", "application/zip");
                if (!get) { ex.sendResponseHeaders(200, -1); return; }
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(body); }
            } finally {
                ex.close();
            }
        }

        private static byte[] buildZip() throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream z = new ZipOutputStream(bytes)) {
                put(z, "pack.mcmeta",
                        "{\"pack\":{\"description\":\"Scythes plugin textures\",\"min_format\":88,\"max_format\":88}}");
                for (Tier tier : Tier.values()) {
                    String name = tier.id + "_scythe";
                    String hoe = tier.base.name().toLowerCase(Locale.ROOT);
                    put(z, "assets/scythes/textures/item/" + name + ".png", texture(tier));
                    put(z, "assets/scythes/models/item/" + name + ".json",
                            "{\"parent\":\"minecraft:item/handheld\",\"textures\":{\"layer0\":\"scythes:item/" + name + "\"}}");
                    put(z, "assets/minecraft/items/" + hoe + ".json",
                            "{\"model\":{\"type\":\"minecraft:select\",\"property\":\"minecraft:custom_model_data\",\"index\":0,"
                                    + "\"cases\":[{\"when\":\"" + tier.modelKey() + "\",\"model\":{\"type\":\"minecraft:model\",\"model\":\"scythes:item/" + name + "\"}}],"
                                    + "\"fallback\":{\"type\":\"minecraft:model\",\"model\":\"minecraft:item/" + hoe + "\"}}}");
                }
            }
            return bytes.toByteArray();
        }

        private static byte[] texture(Tier tier) throws IOException {
            int[] p = tier.palette;
            BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    int rgb = switch (SPRITE[y].charAt(x)) {
                        case 'o' -> p[0]; case 'B' -> p[1]; case 'b' -> p[2]; case 'L' -> p[3];
                        case 'h' -> p[4]; case 'H' -> p[5]; case 'k' -> p[6];
                        default -> -1;
                    };
                    if (rgb >= 0) img.setRGB(x, y, 0xFF000000 | rgb);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        }

        private static void put(ZipOutputStream z, String path, String text) throws IOException {
            put(z, path, text.getBytes(StandardCharsets.UTF_8));
        }

        private static void put(ZipOutputStream z, String path, byte[] data) throws IOException {
            ZipEntry e = new ZipEntry(path);
            e.setTime(FIXED_TIME);
            z.putNextEntry(e);
            z.write(data);
            z.closeEntry();
        }
    }
}
