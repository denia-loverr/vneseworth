package vn.worth;

import io.netty.channel.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.Inventory;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** Transforms outbound snapshots only. Inventory contents and client click packets stay server-owned. */
final class Lore implements Listener {
    private static final String NAME="vneseworth_lore";
    private final Worth plugin;
    private final Map<UUID,Hook> hooks=new ConcurrentHashMap<>();
    private final Nms nms;

    Lore(Worth plugin) throws ReflectiveOperationException {
        this.plugin=plugin;
        nms=new Nms(plugin.prices);
    }
    @EventHandler public void join(PlayerJoinEvent e){attach(e.getPlayer());}
    @EventHandler public void quit(PlayerQuitEvent e){detach(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void open(InventoryOpenEvent e){
        Hook h=hooks.get(e.getPlayer().getUniqueId());
        if(h==null) return;
        Inventory inv=e.getInventory();
        Map<Integer,String> preset=new HashMap<>();
        if(!physical(inv)) {
            for(int i=0;i<inv.getSize();i++) {
                var stack=inv.getItem(i);
                if(stack!=null && !stack.isEmpty()) preset.put(i,stack.getType().getKey().toString());
            }
        }
        h.preset=Map.copyOf(preset);
    }
    private boolean physical(Inventory inv){
        return inv.getType()==InventoryType.ENDER_CHEST || inv.getLocation()!=null || inv.getHolder(false) instanceof org.bukkit.entity.Entity;
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void closed(InventoryCloseEvent e){
        Hook h=hooks.get(e.getPlayer().getUniqueId());
        if(h!=null){
            h.preset=Map.of();
            if(!physical(e.getInventory()) && e.getPlayer() instanceof Player p) refresh(p);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void mode(PlayerGameModeChangeEvent e){
        Hook h=hooks.get(e.getPlayer().getUniqueId());
        if(h!=null){h.creative=e.getNewGameMode()==GameMode.CREATIVE; refresh(e.getPlayer());}
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void click(InventoryClickEvent e){
        if(e.getWhoClicked() instanceof Player p && e.getAction()!=InventoryAction.NOTHING) refresh(p);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void drag(InventoryDragEvent e){if(e.getWhoClicked() instanceof Player p) refresh(p);}
    private void refresh(Player p){
        Hook h=hooks.get(p.getUniqueId());
        if(h==null || h.queued || !plugin.isEnabled()) return;
        h.queued=true;
        p.getScheduler().run(plugin,task -> {
            h.queued=false;
            if(!h.creative && !h.disabled) p.updateInventory();
        },null);
    }
    void attach(Player p){
        try {
            Object handle=p.getClass().getMethod("getHandle").invoke(p);
            Object listener=handle.getClass().getField("connection").get(handle);
            Field connection=Class.forName("net.minecraft.server.network.ServerCommonPacketListenerImpl").getDeclaredField("connection");
            connection.setAccessible(true);
            Field channel=Class.forName("net.minecraft.network.Connection").getDeclaredField("channel");
            channel.setAccessible(true);
            Channel ch=(Channel)channel.get(connection.get(listener));
            Hook h=new Hook(ch,p.getGameMode()==GameMode.CREATIVE);
            hooks.put(p.getUniqueId(),h);
            ch.pipeline().addBefore("packet_handler",NAME,h);
            refresh(p);
        } catch (ReflectiveOperationException | RuntimeException ex){
            plugin.getLogger().log(Level.WARNING,"Không gắn được lore cho "+p.getName(),ex);
        }
    }
    void close(){hooks.keySet().forEach(this::detach);}
    private void detach(UUID id){
        Hook h=hooks.remove(id);
        if(h!=null){
            h.disabled=true;
            h.channel.eventLoop().execute(() -> {if(h.channel.pipeline().get(NAME)==h) h.channel.pipeline().remove(h);});
        }
    }
    private final class Hook extends ChannelOutboundHandlerAdapter {
        final Channel channel;
        volatile boolean creative, disabled;
        volatile Map<Integer,String> preset=Map.of();
        boolean queued;
        Hook(Channel channel,boolean creative){this.channel=channel;this.creative=creative;}
        @Override public void write(ChannelHandlerContext ctx,Object msg,ChannelPromise promise){
            Object out=msg;
            if(!creative && !disabled) try {out=nms.packet(msg,preset);}
            catch(ReflectiveOperationException | RuntimeException ex){
                disabled=true;
                plugin.getLogger().log(Level.WARNING,"Tắt lore do lỗi gói vật phẩm",ex);
            }
            ctx.write(out,promise);
        }
    }

    private static final class Nms {
        private final Map<String,Long> rates=new HashMap<>();
        private final Class<?> stack=Class.forName("net.minecraft.world.item.ItemStack");
        private final Class<?> type=Class.forName("net.minecraft.core.component.DataComponentType");
        private final Class<?> lore=Class.forName("net.minecraft.world.item.component.ItemLore");
        private final Object key=Class.forName("net.minecraft.core.component.DataComponents").getField("LORE").get(null);
        private final Object registry=Class.forName("net.minecraft.core.registries.BuiltInRegistries").getField("ITEM").get(null);
        private final Method id=Class.forName("net.minecraft.core.Registry").getMethod("getKey",Object.class);
        private final Method item=stack.getMethod("getItem"), count=stack.getMethod("getCount"), copy=stack.getMethod("copy");
        private final Method patch=stack.getMethod("getComponentsPatch"), empty=patch.getReturnType().getMethod("isEmpty");
        private final Method set=stack.getMethod("set",type,Object.class);
        private final Method literal=Class.forName("net.minecraft.network.chat.Component").getMethod("literal",String.class);
        private final Class<?> format=Class.forName("net.minecraft.ChatFormatting");
        private final Object green=format.getField("GREEN").get(null);
        private final Class<?> style=Class.forName("net.minecraft.network.chat.Style");
        private final Object priceStyle=style.getMethod("withItalic",Boolean.class).invoke(
            style.getMethod("withColor",format).invoke(style.getField("EMPTY").get(null),green),false);
        private final Method applyStyle=literal.getReturnType().getMethod("withStyle",style);
        private final Constructor<?> line=lore.getConstructor(List.class);
        private final Constructor<?> content=packetClass("ContainerSetContent").getConstructor(int.class,int.class,List.class,stack);
        private final Constructor<?> slot=packetClass("ContainerSetSlot").getConstructor(int.class,int.class,int.class,stack);
        private final Constructor<?> cursor=packetClass("SetCursorItem").getConstructor(stack);
        private final Constructor<?> player=packetClass("SetPlayerInventory").getConstructor(int.class,stack);
        private static Class<?> packetClass(String name) throws ClassNotFoundException {
            return Class.forName("net.minecraft.network.protocol.game.Clientbound"+name+"Packet");
        }
        Nms(Map<Material,Long> prices) throws ReflectiveOperationException {
            prices.forEach((m,v) -> rates.put(m.getKey().toString(),v));
        }
        Object decorate(Object original) throws ReflectiveOperationException {
            return decorate(original,null);
        }
        Object decorate(Object original,String preset) throws ReflectiveOperationException {
            int n=(int)count.invoke(original);
            if(n<=0 || !(boolean)empty.invoke(patch.invoke(original))) return original;
            String material=id.invoke(registry,item.invoke(original)).toString();
            if(material.equals(preset)) return original;
            Long price=rates.get(material);
            if(price==null) return original;
            Object result=copy.invoke(original);
            Object text=applyStyle.invoke(literal.invoke(null,"$"+Money.format(price*n)),priceStyle);
            set.invoke(result,key,line.newInstance(List.of(text)));
            return result;
        }
        private Object read(Object msg,String name) throws ReflectiveOperationException {return msg.getClass().getMethod(name).invoke(msg);}
        Object packet(Object msg,Map<Integer,String> preset) throws ReflectiveOperationException {
            Class<?> cls=msg.getClass();
            if(cls==slot.getDeclaringClass()) {
                int window=(int)read(msg,"getContainerId"), index=(int)read(msg,"getSlot");
                return slot.newInstance(window,read(msg,"getStateId"),index,decorate(read(msg,"getItem"),window>0 ? preset.get(index) : null));
            }
            if(cls==cursor.getDeclaringClass()) return cursor.newInstance(decorate(read(msg,"contents")));
            if(cls==player.getDeclaringClass()) return player.newInstance(read(msg,"slot"),decorate(read(msg,"contents")));
            if(cls==content.getDeclaringClass()){
                var items=new ArrayList<>();
                int window=(int)read(msg,"containerId");
                for(Object s:(List<?>)read(msg,"items")) items.add(decorate(s,window>0 ? preset.get(items.size()) : null));
                return content.newInstance(window,read(msg,"stateId"),items,decorate(read(msg,"carriedItem")));
            }
            return msg;
        }
    }
}
