import gtnhclienttweaks.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import java.nio.file.*;
import java.util.*;

public class VerifyScale extends ClassLoader {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        if (args[0].equals("restart")) {
            check(Scale.position(3)==4);
            System.out.println("Restart OK");
            return;
        }
        ScalePatch patch = new ScalePatch();
        int total = 0;
        VerifyScale clips = new VerifyScale();
        List<ClassNode> helpers = new ArrayList<>();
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
            if (name.endsWith(".ScaledResolution")) clips.exercise(result);
            if (name.endsWith(".GuiHelper")) helpers.add(c);
            if (name.endsWith(".ControlValueFormatter")) new VerifyScale().formatter(result);
        }
        check(total == 14);
        check(helpers.size()==2);
        for (ClassNode helper : helpers) clips.testClip(helper);
        for(int i=0;i<=11;i++) check(Scale.position(Scale.select(i))==i);
        check(Scale.maximum(6,2560,1440)==7 && Scale.maximum(3,1100,840)==3);
        check(Scale.label("Auto",0).equals("Auto") && Scale.label("4x",4).equals("3.5x"));
        check(Scale.select(4)==3 && Scale.pixels(100,14)==350);
        check(Scale.inset(.5f,1f)>.5f && Scale.inset(.5f,-1f)<.5f);
        Scale.select(3);
        check(Scale.inset(.5f,1f)==.5f);
        Scale.select(4);
        System.out.println("Verified " + total + " class variants");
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
        net.minecraft.client.Minecraft.func_71410_x().field_71474_y.field_74335_Z = Scale.select(4);
        type.getMethod("applyScissor",int.class,int.class,int.class,int.class).invoke(null,10,20,100,80);
        int bottom = c.name.startsWith("codechicken") ? 1440 : 1442;
        check(Arrays.equals(org.lwjgl.opengl.GL11.rect, new int[]{35,bottom-350,350,280}));
    }

    void formatter(byte[] bytes) throws Exception {
        Class<?> type = defineClass(null,bytes,0,bytes.length);
        Object formatter = type.getMethod("guiScale").invoke(null);
        String[] labels = {"options.guiScale.auto","1x","2x","3x","3.5x","4x","5x","6x"};
        for(int i=0;i<labels.length;i++)
            check(type.getMethod("format",int.class).invoke(formatter,i).equals(labels[i]));
    }

    void exercise(byte[] bytes) throws Exception {
        Class<?> sr = defineClass(null,bytes,0,bytes.length);
        net.minecraft.client.Minecraft mc = new net.minecraft.client.Minecraft();
        for (int pos=0;pos<=7;pos++) {
            mc.field_71474_y.field_74335_Z = Scale.select(pos);
            double scale = new double[]{6,1,2,3,3.5,4,5,6}[pos];
            Object res = sr.getConstructors()[0].newInstance(mc,2560,1440);
            check(sr.getMethod("func_78326_a").invoke(res).equals((int)Math.ceil(2560/scale)));
            check(sr.getMethod("func_78328_b").invoke(res).equals((int)Math.ceil(1440/scale)));
            check(sr.getMethod("func_78327_c").invoke(res).equals(2560/scale));
            check(sr.getMethod("func_78324_d").invoke(res).equals(1440/scale));
        }
        check(Scale.select(4)==3 && Scale.quarters(3,0,1200,900)==12);
        check(Scale.quarters(3,3,1024,768)==12);
    }
}
