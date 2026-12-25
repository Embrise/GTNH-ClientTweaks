import gtnhclienttweaks.scale.*;
import gtnhclienttweaks.config.ConfigStore;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import java.nio.file.*;
import java.util.*;

public class VerifyScale extends ClassLoader {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static int select(int position) {
        return Scale.select(position, net.minecraft.client.Minecraft.func_71410_x().field_71474_y.field_74335_Z);
    }

    /** Execute the actual patched write sequence against the native integer-field stub. */
    void exerciseSliderWrite(ClassNode transformed) throws Exception {
        MethodInsnNode select = null;
        for (MethodNode method : transformed.methods) for (AbstractInsnNode n : method.instructions.toArray()) {
            if (n instanceof MethodInsnNode && ((MethodInsnNode)n).owner.equals("gtnhclienttweaks/scale/Scale")
                    && ((MethodInsnNode)n).name.equals("select")) select = (MethodInsnNode)n;
        }
        check(select != null && select.desc.equals("(II)I"));
        AbstractInsnNode write = select.getNext();
        check(write instanceof FieldInsnNode && write.getOpcode() == Opcodes.PUTFIELD);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "SliderWriteProbe", null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "apply",
            "(Lnet/minecraft/client/settings/GameSettings;I)V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitVarInsn(Opcodes.ILOAD, 1);
        for (AbstractInsnNode n = select.getPrevious().getPrevious().getPrevious(); ; n = n.getNext()) {
            n.accept(mv);
            if (n == write) break;
        }
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd(); cw.visitEnd();
        byte[] bytes = cw.toByteArray();
        java.lang.reflect.Method apply = defineClass("SliderWriteProbe", bytes, 0, bytes.length)
            .getMethod("apply", net.minecraft.client.settings.GameSettings.class, int.class);
        net.minecraft.client.settings.GameSettings settings = new net.minecraft.client.settings.GameSettings();
        byte[] original = Files.readAllBytes(ConfigStore.PATH);
        try {
            apply.invoke(null, settings, 5); // 3.5x
            check(settings.field_74335_Z == 3 && Scale.position(3) == 5);
            byte[] newer = "configVersion=999\nscale=3.5\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            Files.write(ConfigStore.PATH, newer);
            apply.invoke(null, settings, 3); // failed 2.5x must not become 2x or change the half base
            check(settings.field_74335_Z == 3 && Scale.position(3) == 5 && Scale.quarters(3,3,1120,840) == 14
                && Arrays.equals(newer, Files.readAllBytes(ConfigStore.PATH)));
            Files.write(ConfigStore.PATH, original);
            apply.invoke(null, settings, 6); // 4x
            check(settings.field_74335_Z == 4 && Scale.position(4) == 6);
            // The config path itself is an unreadable configuration, not a writable file.
            Files.delete(ConfigStore.PATH);
            Files.createDirectory(ConfigStore.PATH);
            try {
                apply.invoke(null, settings, 5);
                check(settings.field_74335_Z == 4 && Scale.position(4) == 6 && Files.isDirectory(ConfigStore.PATH));
            } finally { Files.delete(ConfigStore.PATH); }
        } finally {
            Files.write(ConfigStore.PATH, original);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("restart")) {
            check(Scale.position(8)==15 && Scale.quarters(8,8,3840,2160)==34);
            System.out.println("Restart OK");
            return;
        }
        ScalePatch patch = new ScalePatch();
        int total = 0;
        VerifyScale clips = new VerifyScale();
        List<ClassNode> helpers = new ArrayList<>();
        List<ClassNode> renderers = new ArrayList<>();
        for (java.io.File f : new java.io.File(".").listFiles()) {
            if (!f.getName().endsWith(".class")) continue;
            byte[] bytes = Files.readAllBytes(f.toPath());
            String name = new ClassReader(bytes).getClassName().replace('/', '.');
            byte[] result = patch.transform(name,name,bytes);
            if (result == bytes) continue;
            total++;
            ClassNode c = new ClassNode();
            new ClassReader(result).accept(c, 0);
            for (MethodNode m : c.methods) new Analyzer<>(new BasicVerifier()).analyze(c.name,m);
            if (name.endsWith(".LoadingScreenRenderer")) {
                check(calls(c,"outputWidth")==2 && calls(c,"outputHeight")==2 && calls(c,"limit")==8);
                verifyFallback(patch, name, bytes);
            }
            if (calls(c,"limit")>0) renderers.add(c);
            if (name.endsWith(".EntityRenderer") || name.endsWith(".HUDCaching")) check(calls(c,"limit")==4);
            if (name.endsWith(".ScaledResolution")) clips.exercise(result);
            if (name.endsWith(".GuiHelper")) helpers.add(c);
            if (name.endsWith(".ControlValueFormatter")) new VerifyScale().formatter(result);
            if (name.endsWith(".SodiumGameOptionPages")) new VerifyScale().exerciseSliderWrite(c);
        }
        check(total == 16);
        check(helpers.size()==2);
        for (ClassNode helper : helpers) clips.testClip(helper);
        clips.testMods(patch);
        int projections = 0;
        for (ClassNode renderer : renderers) projections += clips.runProjections(renderer, projections);
        check(projections == 5);
        System.out.println("Executed " + projections + " projection paths");
        testProjection();
        for(int i=0;i<=16;i++) check(Scale.position(select(i))==i);
        for(int base=2;base<=12;base++) {
            int w=320*base+160, h=240*base+120, pos=2*base-1;
            check(select(pos)==base && Scale.label("",pos).equals(base+".5x"));
            check(Scale.maximum(base,w,h)==pos && Scale.maximum(base,w-1,h)==pos-1);
            check(Scale.maximum(base,w,h-1)==pos-1);
            check(Scale.quarters(base,base,w-1,h)==4*base && Scale.quarters(base,base,w,h-1)==4*base);
            check(Scale.quarters(base,base,w,h)==4*base+2 && Scale.quarters(base,0,w,h)==4*base);
            check(ConfigStore.scale(ConfigStore.load()).equals(base+".5"));
        }
        for(String bad:new String[]{"1.5","4.0","4.25","NaN","Infinity","7000000.5"})
            check(ConfigStore.normalizeScale(bad).equals("3.0"));
        check(Scale.maximum(4,1920,1080)==7 && Scale.maximum(9,3840,2160)==16);
        check(Scale.maximum(6,2560,1440)==10 && Scale.maximum(3,1100,840)==4);
        // Angelica keeps the 3x option even when the window only fits 1x or 2x.
        check(Scale.maximum(3,300,288)==4 && Scale.maximum(3,816,512)==4);
        check(Scale.maximum(3,800,600)==4 && Scale.maximum(3,1120,840)==5);
        check(select(3)==2 && Scale.quarters(2,2,800,600)==10);
        check(Scale.quarters(2,2,799,600)==8 && Scale.quarters(2,2,800,599)==8);
        check(Scale.quarters(2,0,800,600)==8 && Scale.quarters(3,3,1120,840)==12);
        check(Scale.label("Auto",0).equals("Auto") && Scale.label("5x",5).equals("3.5x"));
        net.minecraft.client.Minecraft.func_71410_x().field_71474_y.field_74335_Z=select(5);
        check(GuiPixels.pixels(100,14)==350);
        check(Scale.inset(.5f,1f)>.5f && Scale.inset(.5f,-1f)<.5f);
        select(4);
        check(Scale.inset(.5f,1f)==.5f);
        select(15);
        System.out.println("Verified " + total + " class variants");
    }

    static void verifyFallback(ScalePatch patch, String name, byte[] bytes) {
        ClassNode unknown = new ClassNode();
        new ClassReader(bytes).accept(unknown,0);
        unknown.methods.removeIf(m -> m.name.equals("func_73718_a"));
        ClassWriter out = new ClassWriter(0);
        unknown.accept(out);
        byte[] incomplete = out.toByteArray();
        check(patch.transform(name,name,incomplete)==incomplete);
    }

    // Execute the transformed glOrtho argument expressions. Replace just the GL sink
    // and bind each original resolution local to the test's ScaledResolution.
    int runProjections(ClassNode renderer, int firstId) throws Exception {
        Class<?> sr = loadClass("net.minecraft.client.gui.ScaledResolution");
        int count = 0;
        for (MethodNode m : renderer.methods) {
            if (!m.name.equals("func_78478_c") && !m.name.equals("setupOverlay")
                    && !m.name.equals("func_73718_a") && !m.name.equals("func_73722_d")) continue;
            AbstractInsnNode start = null;
            for (AbstractInsnNode n : m.instructions.toArray()) {
                if (n.getOpcode()==Opcodes.DCONST_0 && start==null) start=n;
                if (!(n instanceof MethodInsnNode) || !((MethodInsnNode)n).name.equals("glOrtho")) continue;
                boolean logical = false;
                ClassWriter out = new ClassWriter(ClassWriter.COMPUTE_MAXS);
                out.visit(Opcodes.V1_8,Opcodes.ACC_PUBLIC,renderer.name+"Probe"+(firstId+count),null,"java/lang/Object",null);
                MethodVisitor probe = out.visitMethod(Opcodes.ACC_PUBLIC|Opcodes.ACC_STATIC,"run",
                        "(Lnet/minecraft/client/gui/ScaledResolution;)V",null,null);
                probe.visitCode();
                for (AbstractInsnNode p=start; p!=n; p=p.getNext()) {
                    if (p.getOpcode()<0) continue;
                    if (p instanceof MethodInsnNode && ((MethodInsnNode)p).name.equals("limit")) logical=true;
                    if (p.getOpcode()==Opcodes.ALOAD) probe.visitVarInsn(Opcodes.ALOAD,0);
                    else p.accept(probe);
                }
                start=null;
                if (!logical) continue;
                probe.visitMethodInsn(Opcodes.INVOKESTATIC,"org/lwjgl/opengl/GL11","glOrtho","(DDDDDD)V",false);
                probe.visitInsn(Opcodes.RETURN);
                probe.visitMaxs(0,0);
                probe.visitEnd();
                out.visitEnd();
                byte[] bytes=out.toByteArray();
                Class<?> type=defineClass(null,bytes,0,bytes.length);
                net.minecraft.client.Minecraft mc=net.minecraft.client.Minecraft.func_71410_x();
                for (int pos : new int[]{0,1,2,3,4,5,6,7,8,9,10}) {
                    mc.field_71474_y.field_74335_Z=select(pos);
                    Object res=sr.getConstructors()[0].newInstance(mc,2560,1440);
                    type.getMethod("run",sr).invoke(null,res);
                    double factor=new double[]{6,1,2,2.5,3,3.5,4,4.5,5,5.5,6}[pos];
                    double offset=factor%1!=0 ? -0.125/factor : 0;
                    boolean loading=renderer.name.endsWith("LoadingScreenRenderer");
                    check(Arrays.equals(org.lwjgl.opengl.GL11.ortho,new double[]{
                            offset,2560/factor+offset,1440/factor+offset,offset,
                            loading?100:1000,loading?300:3000}));
                }
                count++;
            }
        }
        return count;
    }

    static int calls(ClassNode c,String name) {
        int count=0;
        for(MethodNode m:c.methods) for(AbstractInsnNode n:m.instructions.toArray())
            if(n instanceof MethodInsnNode && ((MethodInsnNode)n).owner.equals("gtnhclienttweaks/scale/GuiPixels")
                    && ((MethodInsnNode)n).name.equals(name)) count++;
        return count;
    }

    static void testProjection() {
        net.minecraft.client.Minecraft mc=net.minecraft.client.Minecraft.func_71410_x();
        for(int[] size:new int[][]{{2560,1351},{2560,1440},{2560,1600},{1920,1080},{1120,840},{1919,1079}}) {
            mc.field_71443_c=size[0];
            mc.field_71440_d=size[1];
            for(int q:new int[]{4,8,10,12,14,16,18,20,22,24,34}) {
                double scale=q/4.0;
                int w=(int)Math.ceil(size[0]/scale), h=(int)Math.ceil(size[1]/scale);
                check(GuiPixels.outputWidth(w,q)==(scale%1!=0 ? size[0] : w*q/4));
                check(GuiPixels.outputHeight(h,q)==(scale%1!=0 ? size[1] : h*q/4));
                for(int extent:size) {
                    double lo=GuiPixels.limit(0,q), hi=GuiPixels.limit(extent/scale,q);
                    check(hi-lo==extent/scale);
                    if(scale%1==0) check(lo==0 && hi==extent/scale);
                    for(int x=0;x<extent/scale;x++) {
                        double screen=(x-lo)*extent/(hi-lo);
                        check(Math.abs(screen-Math.floor(screen)-.5)>.1);
                        check(Math.round(screen)==GuiPixels.pixels(x,q));
                    }
                }
            }
        }
        mc.field_71443_c=2560;
        mc.field_71440_d=1440;
    }

    void testClip(ClassNode c) throws Exception {
        // Isolate the real patched method so no game or GL context is needed.
        ClassWriter cw = new ClassWriter(0);
        cw.visit(c.version, Opcodes.ACC_PUBLIC, c.name, null, "java/lang/Object", null);
        for (MethodNode m : c.methods) if (m.name.equals("applyScissor")) {
            m.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC;
            m.accept(cw);
        }
        cw.visitEnd();
        byte[] bytes = cw.toByteArray();
        Class<?> type = defineClass(null,bytes,0,bytes.length);
        net.minecraft.client.Minecraft.func_71410_x().field_71474_y.field_74335_Z = select(5);
        type.getMethod("applyScissor",int.class,int.class,int.class,int.class).invoke(null,10,20,100,80);
        check(Arrays.equals(org.lwjgl.opengl.GL11.rect, new int[]{35,1090,350,280}));
        java.lang.reflect.Method clip=type.getMethod("applyScissor",int.class,int.class,int.class,int.class);
        clip.invoke(null,11,21,101,81);
        check(Arrays.equals(org.lwjgl.opengl.GL11.rect,new int[]{39,1083,353,283}));
        net.minecraft.client.Minecraft mc=net.minecraft.client.Minecraft.func_71410_x();
        for(int pos:new int[]{0,1,2,4,6,8,10}) {
            mc.field_71474_y.field_74335_Z=select(pos);
            int s=pos==0?6:mc.field_71474_y.field_74335_Z;
            clip.invoke(null,11,21,101,81);
            check(Arrays.equals(org.lwjgl.opengl.GL11.rect,new int[]{11*s,1440-102*s,101*s,81*s}));
        }
        mc.field_71440_d=1351;
        for (int pos : new int[]{2,3,4,5,6,7,8,9}) {
            mc.field_71474_y.field_74335_Z=select(pos);
            double s=1 + pos / 2.0;
            int base=pos%2==0 && c.name.startsWith("com/gtnewhorizons/modularui/")
                    ? (int)(Math.ceil(1351/s)*s) : 1351;
            clip.invoke(null,11,21,101,81);
            int[] a=org.lwjgl.opengl.GL11.rect;
            check(a[1]==base-(int)(102*s));
            clip.invoke(null,112,102,13,17);
            int[] b=org.lwjgl.opengl.GL11.rect;
            check(a[0]+a[2]==b[0] && a[1]==b[1]+b[3]);
        }
        mc.field_71440_d=1440;
    }

    void testMods(ScalePatch patch) throws Exception {
        Set<String> patched = new TreeSet<>();
        int variants = 0;
        for (java.io.File f : new java.io.File("clips").listFiles()) {
            byte[] bytes = Files.readAllBytes(f.toPath());
            String name = new ClassReader(bytes).getClassName().replace('/', '.');
            byte[] result = patch.transform(name, name, bytes);
            if (name.endsWith(".GuiCraftingTree") || name.endsWith(".GuiInterfaceTerminal")
                    || name.endsWith(".ScreenSpaceOutlineBackend")) {
                check(result == bytes);
                continue;
            }
            if (result == bytes) throw new AssertionError("Missing clip patch: " + name);
            patched.add(name);
            variants++;
            ClassNode c = new ClassNode();
            new ClassReader(result).accept(c, 0);
            for (MethodNode m : c.methods) new Analyzer<>(new BasicVerifier()).analyze(c.name,m);
            if (name.endsWith(".GuiHelper$Scissor")) {
                testLeaderboard(c);
                ClassNode unknown = new ClassNode();
                new ClassReader(bytes).accept(unknown, 0);
                for (MethodNode m : unknown.methods) for (AbstractInsnNode n : m.instructions.toArray())
                    if (n.getOpcode() == Opcodes.DMUL) m.instructions.set(n, new InsnNode(Opcodes.DDIV));
                ClassWriter out = new ClassWriter(0);
                unknown.accept(out);
                byte[] changed = out.toByteArray();
                check(patch.transform(name,name,changed) == changed);
            }
            if (name.endsWith(".GuideNavBar")) testNavigation(c, variants);
            if (name.endsWith(".DisplayScale")) testScaleCache(result);
            if (name.endsWith(".GuidebookLevelRenderer")) check(calls(c,"spanEndingAt") == 2);
        }
        check(patched.size() >= 29 && patched.contains("serverutils.lib.gui.GuiHelper$Scissor"));
        System.out.println("Verified " + patched.size() + " mod classes, " + variants + " variants");
    }

    void testScaleCache(byte[] bytes) throws Exception {
        Class<?> display = defineClass(null, bytes, 0, bytes.length);
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.func_71410_x();
        for (int pos : new int[]{4,5,4}) {
            mc.field_71474_y.field_74335_Z = select(pos);
            check(display.getMethod("scaledWidth").invoke(null).equals(pos == 5 ? 732 : 854));
            check(display.getMethod("scaleFactor").invoke(null).equals(3));
        }
    }

    void testNavigation(ClassNode c, int id) throws Exception {
        ClassWriter out = new ClassWriter(0);
        out.visit(c.version, Opcodes.ACC_PUBLIC, "Navigation" + id, null, "java/lang/Object", null);
        for (MethodNode m : c.methods) if (m.name.equals("setScissor")) {
            m.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC;
            m.accept(out);
        }
        out.visitEnd();
        byte[] bytes = out.toByteArray();
        Class<?> nav = defineClass(null, bytes, 0, bytes.length);
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.func_71410_x();
        mc.field_71474_y.field_74335_Z = select(5);
        java.lang.reflect.Method clip = nav.getMethod("setScissor",mc.getClass(),int.class,int.class,int.class,int.class,int.class);
        clip.invoke(null,mc,11,21,101,81,3);
        check(Arrays.equals(org.lwjgl.opengl.GL11.rect,new int[]{39,1083,353,283}));
        mc.field_71474_y.field_74335_Z = select(3);
        clip.invoke(null,mc,11,21,101,81,2);
        check(Arrays.equals(org.lwjgl.opengl.GL11.rect,new int[]{28,1185,252,202}));
        mc.field_71474_y.field_74335_Z = select(7);
        clip.invoke(null,mc,11,21,101,81,4);
        check(Arrays.equals(org.lwjgl.opengl.GL11.rect,new int[]{50,981,454,364}));
    }

    void testLeaderboard(ClassNode c) throws Exception {
        // The unused synthetic constructor mentions GuiHelper$1, outside this isolated test.
        c.methods.removeIf(m -> (m.access & Opcodes.ACC_SYNTHETIC) != 0);
        ClassWriter out = new ClassWriter(0);
        c.accept(out);
        byte[] bytes = out.toByteArray();
        Class<?> sr = loadClass("net.minecraft.client.gui.ScaledResolution");
        Class<?> scissor = defineClass(null, bytes, 0, bytes.length);
        java.lang.reflect.Constructor<?> ctor = scissor.getDeclaredConstructor(int.class,int.class,int.class,int.class);
        ctor.setAccessible(true);
        java.lang.reflect.Method clip = scissor.getDeclaredMethod("scissor", sr);
        java.lang.reflect.Method crop = scissor.getDeclaredMethod("crop",int.class,int.class,int.class,int.class);
        clip.setAccessible(true);
        crop.setAccessible(true);
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.func_71410_x();
        for (int height : new int[]{1351,1440,839}) {
            mc.field_71440_d = height;
            for (int pos : new int[]{4,5,6,5,4}) {
                mc.field_71474_y.field_74335_Z = select(pos);
                Object res = sr.getConstructors()[0].newInstance(mc,2560,height);
                int base = (Integer)sr.getMethod("func_78325_e").invoke(res);
                boolean half = pos == 5 && height >= 840;
                Object list = ctor.newInstance(287,123,124,140);
                clip.invoke(list, res);
                int bottom = half ? height - 921 : (int)((height/(double)base - 263)*base);
                check(Arrays.equals(org.lwjgl.opengl.GL11.rect, half ? new int[]{1005,bottom,434,490}
                        : new int[]{287*base,bottom,124*base,140*base}));
                if (half) {
                    // Bottom-up integer GUI height (Waila, Opis, LittleTiles).
                    int y = (int)Math.ceil(height / 3.5) - 263;
                    check(GuiPixels.fromBottom(y,14) == bottom && GuiPixels.bottomSpan(140,14,y) == 490);
                    clip.invoke(crop.invoke(list,280,123,108,81), res);
                    check(Arrays.equals(org.lwjgl.opengl.GL11.rect,new int[]{1005,height-714,353,283}));
                    clip.invoke(crop.invoke(list,500,500,3,4), res);
                    check(Arrays.equals(org.lwjgl.opengl.GL11.rect,new int[]{1750,height-1750,0,0}));
                }
            }
        }
        mc.field_71440_d = 1440;
    }

    void formatter(byte[] bytes) throws Exception {
        Class<?> type = defineClass(null,bytes,0,bytes.length);
        Object formatter = type.getMethod("guiScale").invoke(null);
        String[] labels = {"options.guiScale.auto","1x","2x","2.5x","3x","3.5x","4x","4.5x","5x","5.5x","6x"};
        for(int i=0;i<labels.length;i++)
            check(type.getMethod("format",int.class).invoke(formatter,i).equals(labels[i]));
    }

    void exercise(byte[] bytes) throws Exception {
        Class<?> sr = defineClass(null,bytes,0,bytes.length);
        net.minecraft.client.Minecraft mc = new net.minecraft.client.Minecraft();
        for (int pos=0;pos<=10;pos++) {
            mc.field_71474_y.field_74335_Z = select(pos);
            double scale = new double[]{6,1,2,2.5,3,3.5,4,4.5,5,5.5,6}[pos];
            Object res = sr.getConstructors()[0].newInstance(mc,2560,1440);
            check(sr.getMethod("func_78326_a").invoke(res).equals((int)Math.ceil(2560/scale)));
            check(sr.getMethod("func_78328_b").invoke(res).equals((int)Math.ceil(1440/scale)));
            check(sr.getMethod("func_78327_c").invoke(res).equals(2560/scale));
            check(sr.getMethod("func_78324_d").invoke(res).equals(1440/scale));
        }
        check(select(5)==3 && Scale.quarters(3,0,1200,900)==12);
        check(Scale.quarters(3,3,1024,768)==12);
    }
}
