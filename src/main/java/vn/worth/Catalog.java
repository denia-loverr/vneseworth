package vn.worth;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;

final class Catalog implements Listener {
    private final Worth plugin;
    private final Map<UUID,Object> screens = new ConcurrentHashMap<>();
    private static final List<String> SORT = List.of("Giá cao nhất", "Giá thấp nhất", "Theo tên");
    private static final List<String> GROUP = List.of("Tất cả", "Khối", "Công cụ", "Thức ăn", "Trang bị", "Khác");
    Catalog(Worth plugin) { this.plugin = plugin; }
    private static int group(Material m) {
        if (m.isEdible()) return 3;
        if (m.isBlock()) return 1;
        String id = m.name();
        if (id.matches(".*_(PICKAXE|AXE|SHOVEL|HOE)|SHEARS|FISHING_ROD|FLINT_AND_STEEL|BRUSH|COMPASS|CLOCK|SPYGLASS")) return 2;
        if (id.matches(".*_(HELMET|CHESTPLATE|LEGGINGS|BOOTS|SWORD|SPEAR)|BOW|CROSSBOW|ELYTRA|TRIDENT|SHIELD|MACE")) return 4;
        return 5;
    }
    void open(Player p, boolean gui, String query) {
        if (!gui && Bukkit.getPluginManager().isPluginEnabled("ViaVersion"))
            gui = com.viaversion.viaversion.api.Via.getAPI().getPlayerProtocolVersion(p.getUniqueId()).getVersion() < 771;
        new View(p,gui,query).show();
    }
    private final class View {
        final Player player;
        final boolean gui;
        String query;
        int page, sort, filter;
        View(Player player, boolean gui, String query) { this.player=player; this.gui=gui; this.query=query; }
        void show() {
            int size = gui ? 45 : 8;
            String needle = query.strip().replace(' ','_').toUpperCase(Locale.ROOT);
            Comparator<Material> byName = Comparator.comparing(Material::name);
            Comparator<Material> price = Comparator.comparingLong(plugin.prices::get);
            var items = plugin.prices.keySet().stream().filter(m -> m.name().contains(needle) && (filter == 0 || group(m)==filter))
                .sorted((sort==0 ? price.reversed() : sort==1 ? price : byName).thenComparing(byName)).toList();
            int last = Math.max(0,(items.size()-1)/size);
            page = Math.clamp(page,0,last);
            var part = items.subList(page*size,Math.min(items.size(),(page+1)*size));
            String title = "ʙảɴɢ ɢɪá (Page " + (page+1) + ")";
            if (gui) new Chest(this,title,part,last);
            else dialog(title,part,last);
        }
        void change(int slot) {
            switch (slot) {
                case 45 -> page--;
                case 53 -> page++;
                case 48 -> { sort=(sort+1)%SORT.size(); page=0; }
                case 50 -> { filter=(filter+1)%GROUP.size(); page=0; }
                case 49 -> { page=0; query=""; }
                default -> { return; }
            }
            show();
        }
        ActionButton button(Object token,String name,Consumer<String> action) {
            return ActionButton.builder(text(name)).width(140).action(DialogAction.customClick((response,who) -> {
                if (who!=player || !screens.remove(player.getUniqueId(),token)) return;
                String value = response==null ? query : Objects.toString(response.getText("search"),query);
                player.getScheduler().run(plugin,t -> action.accept(value),null);
            },ClickCallback.Options.builder().uses(1).build())).build();
        }
        void dialog(String title,List<Material> items,int last) {
            var token = new Object();
            screens.put(player.getUniqueId(),token);
            List<DialogBody> body = new ArrayList<>();
            for (Material m : items) {
                var stack = ItemStack.of(m);
                Component line = stack.effectiveName().color(WHITE).append(text(" - ")).append(text("$"+Money.format(plugin.prices.get(m)),GREEN));
                body.add(DialogBody.item(stack,DialogBody.plainMessage(line),false,true,20,20));
            }
            if (items.isEmpty()) body.add(DialogBody.plainMessage(text("Không tìm thấy vật phẩm",RED)));
            var base = DialogBase.builder(text(title)).canCloseWithEscape(true).body(body)
                .inputs(List.of(DialogInput.text("search",280,text("Tìm theo tên tiếng Anh"),true,query,64,null))).build();
            var buttons = new ArrayList<ActionButton>();
            buttons.add(button(token,"Tìm kiếm",s -> {query=s; page=0; show();}));
            buttons.add(button(token,"Làm mới",s -> change(49)));
            buttons.add(button(token,SORT.get(sort),s -> change(48)));
            buttons.add(button(token,GROUP.get(filter),s -> change(50)));
            if (page>0) buttons.add(button(token,"← Trang trước",s -> change(45)));
            if (page<last) buttons.add(button(token,"Trang sau →",s -> change(53)));
            player.showDialog(Dialog.create(f -> f.empty().base(base).type(DialogType.multiAction(buttons,null,2))));
        }
    }
    private final class Chest implements InventoryHolder {
        final Inventory inv;
        final View view;
        Chest(View v,String title,List<Material> part,int last) {
            view=v;
            inv=Bukkit.createInventory(this,54,text(title,DARK_GRAY));
            for (Material m:part) {
                var stack=ItemStack.of(m);
                var name=stack.effectiveName();
                stack.editMeta(meta -> {
                    meta.displayName(name.color(TextColor.color(0x74F6B1)).decoration(TextDecoration.ITALIC,false));
                    meta.lore(List.of(text("$"+Money.format(plugin.prices.get(m)),GREEN).decoration(TextDecoration.ITALIC,false)));
                });
                inv.addItem(stack);
            }
            if (part.isEmpty()) control(22,Material.BARRIER,"ᴛʀốɴɢ",List.of("Không tìm thấy vật phẩm"),-1);
            if (v.page>0) control(45,Material.ARROW,"← ᴛʀᴀɴɢ ᴛʀướᴄ",List.of("Xem trang trước"),-1);
            if (v.page<last) control(53,Material.ARROW,"ᴛʀᴀɴɢ sᴀᴜ →",List.of("Xem trang sau"),-1);
            control(48,Material.CAULDRON,"sắᴘ xếᴘ",SORT,v.sort);
            control(49,Material.ANVIL,"ʟàᴍ ᴍớɪ",List.of("Cập nhật bảng giá"),-1);
            control(50,Material.HOPPER,"ʟọᴄ ᴠậᴛ ᴘʜẩᴍ",GROUP,v.filter);
            if (v.player.openInventory(inv)!=null) screens.put(v.player.getUniqueId(),this);
        }
        void control(int slot, Material type,String name,List<String> options,int selected) {
            var item=ItemStack.of(type);
            item.editMeta(meta -> {
                meta.displayName(text(name,TextColor.color(0x74F6B1)).decoration(TextDecoration.ITALIC,false));
                List<Component> lines=new ArrayList<>();
                for (int i = 0; i < options.size(); i++) {
                    lines.add(text((selected < 0 ? "" : "• ") + options.get(i), i == selected ? TextColor.color(0x74F6B1) : WHITE)
                            .decoration(TextDecoration.ITALIC, false));
                }
                meta.lore(lines);
            });
            inv.setItem(slot,item);
        }
        public Inventory getInventory(){return inv;}
    }
    @EventHandler public void click(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Chest c)) return;
        e.setCancelled(true);
        int slot=e.getRawSlot();
        Player p=c.view.player;
        if (slot<45 || slot>53 || e.getCurrentItem()==null || !p.equals(e.getWhoClicked()) || !e.isLeftClick() || !screens.remove(p.getUniqueId(),c)) return;
        p.getScheduler().run(plugin,t -> {if(p.getOpenInventory().getTopInventory().getHolder(false)==c) c.view.change(slot);},null);
    }
    @EventHandler public void drag(InventoryDragEvent e) { if(e.getInventory().getHolder(false) instanceof Chest) e.setCancelled(true); }
    @EventHandler public void close(InventoryCloseEvent e) {if(e.getInventory().getHolder(false) instanceof Chest c) screens.remove(e.getPlayer().getUniqueId(),c);}
    @EventHandler public void quit(PlayerQuitEvent e) { screens.remove(e.getPlayer().getUniqueId()); }
}
