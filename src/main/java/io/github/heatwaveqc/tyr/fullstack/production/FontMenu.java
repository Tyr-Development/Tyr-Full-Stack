package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.*;
import net.minecraft.core.Direction;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import static io.github.heatwaveqc.tyr.fullstack.production.FontRegistration.FontTile;

/** Read-only representative slots. The server routes clicks to the authoritative bulk inventory. */
public final class FontMenu extends AbstractContainerMenu {
    public static final List<String> IDS=List.of("core","ns_a","ns_b","ns_modifier","ns_primary","ns_secondary","ns_tertiary",
            "ew_a","ew_b","ew_modifier","ew_primary","ew_secondary","ew_tertiary");
    private final SimpleContainer view=new SimpleContainer(IDS.size());
    private final SimpleContainerData data=new SimpleContainerData(20);
    private final FontTile tile;
    static boolean supports(ProducerTopology layout) {
        return layout.channels().size()==2 && layout.slots().size()==IDS.size()
            && layout.channels().getFirst().id().equals("ns") && layout.channels().getLast().id().equals("ew")
            && layout.slots().stream().allMatch(s->IDS.contains(s.id()));
    }
    static String target(Direction face,double y) {
        if(!face.getAxis().isHorizontal()) return null;
        if(y>=5/16.0 && y<=9/16.0) return switch(face) {
            case NORTH -> "ns_a"; case SOUTH -> "ns_b";
            case EAST -> "ew_a"; case WEST -> "ew_b"; default -> null;
        };
        return y<3.75/16.0?(face.getAxis()==Direction.Axis.Z?"ns_modifier":"ew_modifier"):null;
    }

    public FontMenu(int id,Inventory inventory) { this(id,inventory,null); }
    FontMenu(int id,Inventory inventory,FontTile tile) {
        super(FontRegistration.MENU.get(),id);
        this.tile=tile;
        for(int i=0;i<IDS.size();i++) {
            int column=(i-1)%6;
            int x=i==0?91:15+column*24+(column>=3?32:0);
            int y=i==0?17:i<=6?49:82;
            addSlot(new Slot(view,i,x,y) {
                @Override public boolean mayPlace(ItemStack stack) { return false; }
                @Override public boolean mayPickup(Player player) { return false; }
            });
        }
        for(int row=0;row<3;row++) for(int col=0;col<9;col++)
            addSlot(new Slot(inventory,9+row*9+col,19+col*18,116+row*18));
        for(int i=0;i<9;i++) addSlot(new Slot(inventory,i,19+i*18,174));
        addDataSlots(data);
        refresh();
    }
    @Override public boolean stillValid(Player player) { return tile==null || tile.usable(player); }
    @Override public boolean canTakeItemForPickAll(ItemStack stack,Slot slot) { return slot.container!=view; }
    @Override public void broadcastChanges() { refresh(); super.broadcastChanges(); }
    public int count(int index) { return data.get(index)&65535; }
    public int status(int track,int field) { return data.get(13+track*3+field); }
    public boolean enabled() { return data.get(19)!=0; }

    private void refresh() {
        if(tile==null) return;
        var inventory=tile.inventory();
        for(int i=0;i<IDS.size();i++) {
            var id=IDS.get(i);
            var fluid=inventory.socketFluid(id);
            var item=inventory.itemIdentity(id);
            if(!fluid.isEmpty()) {
                var bucket=fluid.getFluid().getBucket();
                item=new ItemStack(bucket==Items.AIR?Items.GLASS_BOTTLE:bucket);
                item.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,fluid.getHoverName());
            }
            if(!ItemStack.matches(view.getItem(i),item)) view.setItem(i,item);
            data.set(i,(int)Math.min(65535,fluid.isEmpty()?inventory.count(id):fluid.getAmount()));
        }
        var channels=tile.diagnosticSnapshot().channels();
        for(int i=0;i<2;i++) {
            var channel=channels.get(i==0?"ns":"ew");
            int bitmask=0;
            for(int slot=0;slot<3;slot++)
                if(channel.harvestBlockedSlots().contains(IDS.get(4+i*6+slot))) bitmask|=1<<slot;
            data.set(13+i*3,channel.readiness().ordinal());
            data.set(14+i*3,channel.outcome().ordinal());
            data.set(15+i*3,bitmask);
        }
        data.set(19,tile.enabled()?1:0);
    }

    @Override public void clicked(int index,int button,ClickType type,Player player) {
        if(index<0 || index>=IDS.size()) { super.clicked(index,button,type,player); return; }
        if(tile==null || !stillValid(player)) return;
        if(type==ClickType.QUICK_MOVE) { quickMoveStack(player,index); return; }
        if(type!=ClickType.PICKUP) return;
        String id=IDS.get(index);
        var cursor=getCarried();
        if(cursor.isEmpty()) setCarried(tile.take(player,id,button==1?1:Integer.MAX_VALUE));
        else setCarried(tile.insertOrTransfer(player,id,cursor,false));
        refresh();
    }

    @Override public ItemStack quickMoveStack(Player player,int index) {
        if(tile==null || !stillValid(player) || index<0 || index>=IDS.size()) return ItemStack.EMPTY;
        var result=tile.take(player,IDS.get(index),Integer.MAX_VALUE);
        if(!result.isEmpty()) player.getInventory().placeItemBackInInventory(result);
        refresh();
        return ItemStack.EMPTY;
    }
}
