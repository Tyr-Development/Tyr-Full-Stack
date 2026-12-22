package io.github.heatwaveqc.tyr.fullstack.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import io.github.heatwaveqc.tyr.fullstack.production.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.*;
import net.minecraft.client.renderer.texture.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import static io.github.heatwaveqc.tyr.fullstack.production.FontRegistration.FontTile;

/** Client-local animation. Static panels share native atlas sprites across frames until identity or resource reload. */
final class FontRenderer implements BlockEntityRenderer<FontTile> {
    private static final String[] PANELS={"ns_b","ew_a","ns_a","ew_b"};
    private static final int[] OUTPUTS={4,5,6,10,11,12};
    private static final Map<FontTile,Materials> CACHE=new WeakHashMap<>();
    private static final RenderType SOLID=RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
    private static final RenderType GLOW=RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS);

    private record Surface(TextureAtlasSprite sprite,int tint) {}
    private record Materials(FontDisplay display,Surface frame,Surface[] panels,Surface[] bases,
                             Surface signature,Surface glow,List<ItemStack> products) {}
    FontRenderer(BlockEntityRendererProvider.Context context) { CACHE.clear(); }
    static void reset() { CACHE.clear(); }

    private static Surface surface(ItemStack stack) {
        if(stack.isEmpty()) return null;
        var client=Minecraft.getInstance();
        var sprite=stack.getItem() instanceof BlockItem item?
            client.getBlockRenderer().getBlockModel(item.getBlock().defaultBlockState()).getParticleIcon():
            client.getItemRenderer().getModel(stack,null,null,0).getParticleIcon();
        return new Surface(sprite,0xffffffff);
    }
    private static Materials resolve(FontDisplay state) {
        var panels=new Surface[4];
        var bases=new Surface[4];
        var frame=surface(new ItemStack(BuiltInRegistries.BLOCK.get(state.appearance().stone())));
        for(int i=0;i<4;i++) {
            var id=PANELS[i];
            var fluid=state.fluids().get(id);
            if(fluid==null) panels[i]=surface(state.item(id));
            else {
                var ext=IClientFluidTypeExtensions.of(fluid.getFluid());
                var texture=ext.getStillTexture(fluid);
                if(texture!=null) panels[i]=new Surface(Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                    .apply(texture),ext.getTintColor(fluid));
            }
            var target=surface(state.item(i%2==0?"ns_modifier":"ew_modifier"));
            bases[i]=target==null?frame:target;
        }
        var signature=surface(new ItemStack(BuiltInRegistries.ITEM.get(state.appearance().inlay())));
        var products=new ArrayList<ItemStack>();
        for(int index:OUTPUTS) {
            var item=state.item(FontMenu.IDS.get(index));
            if(!item.isEmpty()) products.add(item);
        }
        return new Materials(state,frame,panels,bases,signature,surface(new ItemStack(Blocks.SEA_LANTERN)),products);
    }
    @Override public AABB getRenderBoundingBox(FontTile tile) {
        return new AABB(tile.getBlockPos()).inflate(.12,0,.12).expandTowards(0,.55,0);
    }
    @Override public void render(FontTile tile,float partial,PoseStack pose,MultiBufferSource buffers,int light,int overlay) {
        if(tile.getLevel()==null) return;
        var state=tile.display();
        var mat=CACHE.get(tile);
        if(mat==null || mat.display()!=state) {
            mat=resolve(state);
            CACHE.put(tile,mat);
        }
        long now=tile.getLevel().getGameTime();
        float time=(now%24000)+partial;
        int active=state.running();
        boolean red=state.warningUntil()>now;
        pose.pushPose();
        pose.translate(.5,0,.5);
        pose.scale(1/16f,1/16f,1/16f);
        for(int i=0;i<4;i++) {
            var out=buffers.getBuffer(SOLID);
            face(pose,out,mat.bases()[i],-8,0,8,3.75f,8.01f,light);
            face(pose,out,mat.frame(),-7,5,7,8.5f,7.01f,light);
            face(pose,out,mat.panels()[i],-3.5f,5.35f,3.5f,8.65f,8.04f,light);
            pose.mulPose(Axis.YP.rotationDegrees(90));
        }
        pose.pushPose();
        pose.mulPose(Axis.XP.rotationDegrees(-90));
        face(pose,buffers.getBuffer(SOLID),mat.frame(),-6,-6,6,6,9.01f,light);
        face(pose,buffers.getBuffer(SOLID),mat.signature(),-2.5f,-2.5f,2.5f,2.5f,9.04f,light);
        pose.popPose();
        var tool=state.item("core");
        if(!tool.isEmpty()) {
            double bob=active==0?0:Math.sin(time*(active==1?.065:.13))*.43;
            drawItem(tool,pose,buffers,0,12.18+bob,0,5.6f,0,light);
        }
        int n=mat.products().size();
        for(int i=0;i<n;i++) {
            double angle=i*2*Math.PI/n,radius=n==1?0:5.85;
            drawItem(mat.products().get(i),pose,buffers,Math.sin(angle)*radius,18.45+Math.sin(time*.07+angle)*.46,
                Math.cos(angle)*radius,4.4f,time*1.5f,light);
        }
        if(active>0) {
            int tint=(active==1?0x39000000:0x65000000)|(red?0xff3024:0x50ffe4);
            var glow=new Surface(mat.glow().sprite(),tint);
            var out=buffers.getBuffer(GLOW);
            for(int i=0;i<4;i++) {
                face(pose,out,glow,-3.25f,9,3.25f,15.5f,3.265f,LightTexture.FULL_BRIGHT);
                pose.mulPose(Axis.YP.rotationDegrees(90));
            }
        }
        pose.popPose();
    }

    private static void drawItem(ItemStack item,PoseStack pose,MultiBufferSource buffers,double x,double y,double z,
                                 float size,float yaw,int light) {
        pose.pushPose();
        pose.translate(x,y,z);
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.scale(size,size,size);
        Minecraft.getInstance().getItemRenderer().renderStatic(item,ItemDisplayContext.FIXED,light,OverlayTexture.NO_OVERLAY,
            pose,buffers,Minecraft.getInstance().level,0);
        pose.popPose();
    }
    private static void face(PoseStack pose,VertexConsumer out,Surface material,float x,float y,float endX,float endY,
                             float z,int light) {
        if(material==null) return;
        var s=material.sprite();
        var p=pose.last();
        vertex(p,out,x,y,z,s.getU0(),s.getV1(),material.tint(),light);
        vertex(p,out,endX,y,z,s.getU1(),s.getV1(),material.tint(),light);
        vertex(p,out,endX,endY,z,s.getU1(),s.getV0(),material.tint(),light);
        vertex(p,out,x,endY,z,s.getU0(),s.getV0(),material.tint(),light);
    }
    private static void vertex(PoseStack.Pose pose,VertexConsumer out,float x,float y,float z,float u,float v,int tint,int light) {
        out.addVertex(pose.pose(),x,y,z).setColor(tint).setUv(u,v).setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(light).setNormal(pose,0,0,1);
    }
}
