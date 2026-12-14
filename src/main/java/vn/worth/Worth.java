package vn.worth;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY;

public final class Worth extends JavaPlugin implements Listener {
    final Map<Material,Long> prices = new EnumMap<>(Material.class);
    private YamlConfiguration messages, sounds;
    private Catalog catalog;
    private Lore lore;
    private final Map<UUID,Sale> sales = new ConcurrentHashMap<>();

    private YamlConfiguration load(String name) throws Exception {
        File file = new File(getDataFolder(), name);
        if (!file.exists()) saveResource(name, false);
        var cfg = new YamlConfiguration();
        cfg.load(file);
        return cfg;
    }
    @Override public void onEnable() {
        try {
            messages = load("messages.yml");
            if ("&aĐã bán <count> vật phẩm với giá $<money>.".equals(messages.getString("sold"))) {
                messages.set("sold", "&a+$<money>");
                messages.save(new File(getDataFolder(), "messages.yml"));
            }
            sounds = load("sounds.yml");
            var cfg = load("prices.yml");
            for (var type : Registry.ITEM) {
                Material mat = type.asMaterial();
                long cents = Money.cents(cfg.getString(type.getKey().getKey(), "0"));
                if (mat != null && !mat.isAir() && cents > 0) prices.put(mat, cents);
            }
            catalog = new Catalog(this);
            var manager = getServer().getPluginManager();
            manager.registerEvents(this, this);
            manager.registerEvents(catalog, this);
            try { lore = new Lore(this); }
            catch (ReflectiveOperationException ex) {
                getLogger().log(Level.SEVERE,"Không tương thích NMS, đã tắt lore",ex);
                return;
            }
            manager.registerEvents(lore, this);
            Bukkit.getOnlinePlayers().forEach(lore::attach);
        } catch (Exception ex) {
            getLogger().log(Level.SEVERE, "Không khởi động được vneseworth", ex);
            getServer().getPluginManager().disablePlugin(this);
        }
    }
    @Override public void onDisable() {
        if (lore != null) lore.close();
        for (var sale : sales.values()) sale.finish(false);
    }
    void tell(Player p, String key, int count, long cents) {
        var msg = LegacyComponentSerializer.legacyAmpersand().deserialize(messages.getString(key, "&cLỗi cấu hình.")
            .replace("<count>", "" + count).replace("<money>", Money.format(cents)));
        p.sendMessage(msg);
        p.sendActionBar(msg);
        String sound = sounds.getString(key, "");
        if (!sound.isBlank()) p.playSound(p.getLocation(), sound, 0.6f, 1f);
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(LegacyComponentSerializer.legacyAmpersand().deserialize(messages.getString("player", "")));
            return true;
        }
        if (command.getName().equals("worth")) {
            boolean preview = args.length == 1 && args[0].equalsIgnoreCase("gui");
            if (preview && !p.hasPermission("vneseworth.gui")) tell(p,"denied",0,0);
            else catalog.open(p, preview, preview ? "" : String.join(" ",args));
        } else if (p.getGameMode() != GameMode.SURVIVAL) tell(p,"creative",0,0);
        else {
            var sale = new Sale(p);
            if (sales.putIfAbsent(p.getUniqueId(),sale) == null && p.openInventory(sale.inv) == null) sale.finish(false);
        }
        return true;
    }
    @EventHandler public void close(InventoryCloseEvent e) {
        if (e.getInventory().getHolder(false) instanceof Sale sale && sale.owner.equals(e.getPlayer()))
            sale.finish(e.getReason() == InventoryCloseEvent.Reason.PLAYER && isEnabled());
    }
    @EventHandler public void open(InventoryOpenEvent e) {
        if (e.getInventory().getHolder(false) instanceof Sale s && (!s.owner.equals(e.getPlayer()) || sales.get(s.owner.getUniqueId()) != s)) e.setCancelled(true);
    }
    @EventHandler public void click(InventoryClickEvent e) {
        if (e.getInventory().getHolder(false) instanceof Sale s && (sales.get(s.owner.getUniqueId()) != s || !s.owner.equals(e.getWhoClicked()) || e.getClick().isCreativeAction() || e.getAction() == InventoryAction.UNKNOWN)) e.setCancelled(true);
    }
    @EventHandler public void drag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Sale s && (sales.get(s.owner.getUniqueId()) != s || !s.owner.equals(e.getWhoClicked()))) e.setCancelled(true);
    }

    final class Sale implements InventoryHolder {
        final Settlement settlement = new Settlement();
        final Player owner;
        final Inventory inv;
        Sale(Player p) {
            owner = p;
            inv = Bukkit.createInventory(this,54,text("ʙáɴ ᴠậᴛ ᴘʜẩᴍ",DARK_GRAY));
        }
        public Inventory getInventory() { return inv; }
        void finish(boolean sell) {
            if (!settlement.claim() || !sales.remove(owner.getUniqueId(), this)) return;
            var accepted = new ArrayList<ItemStack>();
            var rejected = new ArrayList<ItemStack>();
            long total = 0;
            int count = 0;
            for (var stack : inv.getContents()) {
                if (stack == null || stack.isEmpty()) continue;
                long price = prices.getOrDefault(stack.getType(),0L);
                // Only plain vanilla stacks: never consume custom items or filled containers.
                if (sell && owner.getGameMode() == GameMode.SURVIVAL && price > 0 && stack.getAmount() <= stack.getMaxStackSize()
                        && stack.isSimilar(ItemStack.of(stack.getType()))) {
                    accepted.add(stack.clone());
                    total += price * stack.getAmount();
                    count += stack.getAmount();
                } else rejected.add(stack.clone());
            }
            inv.clear();
            if (!rejected.isEmpty()) {
                owner.give(rejected, true);
                tell(owner,"returned",0,0);
            }
            if (accepted.isEmpty()) return;
            var economy = Bukkit.getServicesManager().load(Economy.class);
            boolean paid;
            try {
                double amount = total / 100.0;
                paid = Settlement.pay(() -> economy != null && economy.isEnabled() && economy.depositPlayer(owner,amount).transactionSuccess(),
                    () -> owner.give(accepted,true));
            } catch (RuntimeException ex) {
                getLogger().log(Level.SEVERE,"Cần đối soát Vault: " + owner.getUniqueId() + " xu=" + total + " " + accepted,ex);
                tell(owner,"pending",count,total);
                return;
            }
            tell(owner,paid ? "sold" : "failed",count,total);
        }
    }
}
