package io.github.heatwaveqc.tyr.fullstack.client;

import io.github.heatwaveqc.tyr.fullstack.production.*;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** Two distinct production tracks with hoverable diagnostics and true buffer counts. */
@EventBusSubscriber(modid="tyr_full_stack",value=Dist.CLIENT)
public final class FontScreen extends AbstractContainerScreen<FontMenu> {
    /** Expose actual recipe results only, so a disabled test pack has no public entry. */
    @SubscribeEvent public static void creative(net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent event) {
        if(event.getTabKey()!=net.minecraft.world.item.CreativeModeTabs.FUNCTIONAL_BLOCKS) return;
        var level=net.minecraft.client.Minecraft.getInstance().level;
        if(level==null) return;
        var recipes=level.getRecipeManager().getAllRecipesFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING);
        recipes.stream().filter(holder->holder.id().getNamespace().equals("tyr_full_stack")
            && holder.id().getPath().startsWith("geomantic_font/"))
            .sorted(java.util.Comparator.comparing(holder->holder.id().getPath()))
            .map(holder->holder.value().getResultItem(level.registryAccess()))
            .filter(stack->stack.is(FontRegistration.ITEM.get()))
            .forEach(stack->event.accept(stack.copy()));
    }
    @SubscribeEvent public static void reload(net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) manager->FontRenderer.reset());
    }
    @SubscribeEvent public static void menus(RegisterMenuScreensEvent event) {
        event.register(FontRegistration.MENU.get(),FontScreen::new);
    }
    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(FontRegistration.TILE.get(),FontRenderer::new);
    }
    FontScreen(FontMenu menu,Inventory inventory,Component title) {
        super(menu,inventory,title);
        imageWidth=198; imageHeight=198;
    }

    @Override protected void init() {
        super.init();
        for(int i=0;i<3;i++) {
            int id=i;
            var text=Component.literal(i==0?"?":i==1?"<":">");
            var button=net.minecraft.client.gui.components.Button.builder(text,b->{
                if(minecraft.gameMode!=null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId,id);
            }).bounds(leftPos+131+i*20,topPos+17,18,16).build();
            button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(label(i==0?"guide":i==1?"previous":"next")));
            addRenderableWidget(button);
        }
    }
    @Override protected void renderBg(GuiGraphics g,float partial,int x,int y) {
        int l=leftPos,t=topPos;
        g.fill(l,t,l+imageWidth,t+imageHeight,0xffbb9060);
        g.fill(l+1,t+1,l+197,t+197,0xff13232b);
        g.fill(l+5,t+37,l+193,t+70,0xff1c3842);
        g.fill(l+5,t+71,l+193,t+104,0xff302d43);
        for(var slot:menu.slots) {
            int a=l+slot.x,b=t+slot.y;
            g.fill(a-1,b-1,a+17,b+17,0xff607578);
            g.fill(a,b,a+16,b+16,0xff08181e);
        }
    }
    @Override protected void renderLabels(GuiGraphics g,int mouseX,int mouseY) {
        g.drawCenteredString(font,title,99,5,0xfff2d29a);
        if(menu.page()==0) g.drawString(font,label(menu.enabled()?"tool":"disabled"),10,21,0xffe4d2ad,false);
        else g.drawString(font,Component.translatable("font.tyr_full_stack.page",menu.page(),menu.pages()),8,21,0xffe4d2ad,false);
        for(int i=0;i<2;i++) {
            int y=49+33*i;
            int color=i==0?0xff84ded0:0xffc1acf2;
            g.drawString(font,i==0?"N":"E",20,y-10,color,false);
            g.drawString(font,i==0?"S":"W",44,y-10,color,false);
            g.drawCenteredString(font,label("seed"),71,y-10,color);
            g.drawCenteredString(font,label(menu.page()>0?"example":i==0?"ns":"ew"),150,y-10,color);
            var ready=ProducerRuntime.Readiness.values()[menu.status(i,0)];
            var outcome=ProducerRuntime.CycleOutcome.values()[menu.status(i,1)];
            boolean error=outcome==ProducerRuntime.CycleOutcome.INSUFFICIENT_ENERGY
                || outcome==ProducerRuntime.CycleOutcome.PAYMENT_FAILED || outcome==ProducerRuntime.CycleOutcome.OUTPUT_BLOCKED
                || outcome==ProducerRuntime.CycleOutcome.CAPACITY_INVALID || outcome==ProducerRuntime.CycleOutcome.INTERRUPTED;
            String symbol=menu.page()>0?"→":ready==ProducerRuntime.Readiness.INVALID_CONFIGURATION?"X":
                ready==ProducerRuntime.Readiness.UNKNOWN?"?":error?"!":"→";
            g.drawCenteredString(font,symbol,99,y+4,error || symbol.equals("X")?0xffff7168:color);
        }
    }
    private static Component label(String key) { return Component.translatable("font.tyr_full_stack."+key); }
    @Override public void render(GuiGraphics g,int x,int y,float partial) {
        super.render(g,x,y,partial);
        g.pose().pushPose();
        g.pose().translate(leftPos,topPos,230);
        for(int i=0;i<2;i++) for(int j=0;j<3;j++) {
            int slot=4+i*6+j;
            int sx=menu.getSlot(slot).x,sy=menu.getSlot(slot).y;
            int count=menu.count(slot);
            if(count>1) {
                var text=count>=1000?(count/1000)+"k":Integer.toString(count);
                g.drawString(font,text,sx+17-font.width(text),sy+10,0xffffffff);
            }
            if((menu.status(i,2)&(1<<j))!=0) {
                // Fractured violet rift over just the unharvestable outcome.
                for(int k=0;k<13;k++) {
                    int a=sx+9-k/2+(k>6?3:0);
                    g.fill(a-1,sy+1+k,a+3,sy+2+k,0xff591156);
                    g.fill(a,sy+1+k,a+1,sy+2+k,0xffffa6f3);
                }
            }
        }
        g.pose().popPose();
        if(menu.page()>0) {
            if(hoveredSlot!=null && hoveredSlot.hasItem()) renderTooltip(g,x,y);
            return;
        }
        for(int i=0;i<2;i++) if(isHovering(84,48+33*i,29,18,x,y)) {
            var state=ProducerRuntime.Readiness.values()[menu.status(i,0)];
            var outcome=ProducerRuntime.CycleOutcome.values()[menu.status(i,1)];
            String key=outcome==ProducerRuntime.CycleOutcome.NOT_RUN?state.name():outcome.name();
            g.renderTooltip(font,label(key.toLowerCase(Locale.ROOT)),x,y);
            return;
        }
        if(hoveredSlot!=null && hoveredSlot.index<FontMenu.IDS.size()) {
            int n=hoveredSlot.index;
            int col=(n-1)%6;
            if(n>0 && col>=3 && (menu.status((n-1)/6,2)&(1<<(col-3)))!=0) {
                g.renderTooltip(font,label("harvest_blocked"),x,y);
                return;
            }
            if(!hoveredSlot.hasItem()) {
                g.renderTooltip(font,label(n==0?"tool_tip":col<2?"socket_tip":col==2?"seed_tip":"output_tip"),x,y);
                return;
            }
            var name=hoveredSlot.getItem().getHoverName().copy();
            if(menu.count(n)>1) name.append(n>0 && col<2?" • "+menu.count(n)+" mB":" × "+menu.count(n));
            g.renderTooltip(font,name,x,y);
            return;
        }
        renderTooltip(g,x,y);
    }
}
