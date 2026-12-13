package gtnhclienttweaks.scale;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

public final class ScalePatch implements IClassTransformer {
    static final String SR = "net/minecraft/client/gui/ScaledResolution";
    private static final String MC = "net/minecraft/client/Minecraft";
    static final String Q = "fractionalGui$quarters";
    private static final String OPTIONS = "me.jellysquid.mods.sodium.client.gui.";
    private static final String FIELD = "field_74335_Z";

    private static MethodInsnNode hook(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, "gtnhclienttweaks/scale/Scale", name, desc, false);
    }

    static MethodInsnNode pixels(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, "gtnhclienttweaks/scale/GuiPixels", name, desc, false);
    }

    @Override
    public byte[] transform(String name, String target, byte[] bytes) {
        if (bytes == null || target == null) return bytes;
        java.util.function.Predicate<ClassNode> patch;
        switch (target) {
            case "net.minecraft.client.gui.ScaledResolution": patch = ScalePatch::resolutionClass; break;
            case OPTIONS + "SodiumGameOptionPages": patch = ScalePatch::options; break;
            case OPTIONS + "options.control.ControlValueFormatter": patch = ScalePatch::formatter; break;
            case "net.minecraft.client.LoadingScreenRenderer": patch = RenderPatch::loadingScreen; break;
            case "net.minecraft.client.renderer.EntityRenderer":
                patch = c -> RenderPatch.overlay(c, "func_78478_c"); break;
            case "com.gtnewhorizons.angelica.hudcaching.HUDCaching": patch = ScalePatch::hud; break;
            case "betterquesting.api2.client.gui.resources.textures.SlicedTexture":
                patch = ScalePatch::texture; break;
            case "me.flashyreese.mods.reeses_sodium_options.client.gui.frame.AbstractFrame":
            case "com.gtnewhorizons.modularui.api.drawable.GuiHelper":
            case "codechicken.nei.scroll.GuiHelper":
            case "betterquesting.api.utils.RenderUtils":
            case "net.coderbot.iris.gui.GuiUtil": patch = ClipPatch::apply; break;
            default: return bytes;
        }
        ClassNode c = new ClassNode();
        new ClassReader(bytes).accept(c, 0);
        if (!patch.test(c)) {
            System.err.println("[GTNH-ClientTweaks] Skipping unfamiliar renderer: " + target);
            return bytes;
        }
        System.out.println("[GTNH-ClientTweaks] Applied " + target);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        c.accept(writer);
        return writer.toByteArray();
    }

    // A missing synthetic field would break every consumer. Fail early for core wiring.
    private static boolean resolutionClass(ClassNode c) {
        for (MethodNode m : c.methods) {
            if (!m.name.equals("<init>") || !m.desc.equals("(L" + MC + ";II)V")) continue;
            c.fields.add(new FieldNode(ACC_PUBLIC | ACC_FINAL | ACC_SYNTHETIC, Q, "I", null, null));
            if (resolution(m) == 2) return true;
        }
        throw new IllegalStateException("Unsupported ScaledResolution constructor");
    }

    private static boolean options(ClassNode c) {
        int changes = 0;
        for (MethodNode m : c.methods) changes += slider(m);
        if (changes != 3) throw new IllegalStateException("Unsupported GUI scale slider");
        return true;
    }

    private static boolean formatter(ClassNode c) {
        int changes = 0;
        for (MethodNode m : c.methods) {
            if (!m.name.startsWith("lambda$guiScale$") || !m.desc.equals("(I)Ljava/lang/String;")) continue;
            for (AbstractInsnNode n : m.instructions.toArray()) if (n.getOpcode() == ARETURN) {
                m.instructions.insertBefore(n, new VarInsnNode(ILOAD, 0));
                m.instructions.insertBefore(n, hook("label", "(Ljava/lang/String;I)Ljava/lang/String;"));
                changes++;
            }
        }
        if (changes == 0) throw new IllegalStateException("Unsupported GUI scale labels");
        return true;
    }

    private static boolean hud(ClassNode c) {
        int changes = 0;
        for (MethodNode m : c.methods) if (m.name.equals("resolution")) {
            for (AbstractInsnNode n : m.instructions.toArray()) {
                if (n.getOpcode() == GETFIELD && FIELD.equals(((FieldInsnNode)n).name)) {
                    m.instructions.insert(n, hook("position", "(I)I"));
                    changes++;
                }
            }
        }
        return changes == 1 && RenderPatch.overlay(c, "setupOverlay");
    }

    private static boolean texture(ClassNode c) {
        int changes = 0;
        for (MethodNode m : c.methods) if (m.name.equals("addTexturedQuad")) {
            for (AbstractInsnNode n : m.instructions.toArray()) {
                if (n.getOpcode() != FMUL || !(before(n,1) instanceof LdcInsnNode)
                        || !Float.valueOf(1f/256).equals(((LdcInsnNode)before(n,1)).cst)) continue;
                InsnList inset = new InsnList();
                inset.add(new LdcInsnNode(changes < 2 ? 1f : -1f));
                inset.add(hook("inset", "(FF)F"));
                m.instructions.insert(n, inset);
                changes++;
            }
        }
        return changes == 4;
    }

    static AbstractInsnNode next(AbstractInsnNode n) {
        do { n = n.getNext(); } while (n != null && n.getOpcode() < 0);
        return n;
    }

    static AbstractInsnNode before(AbstractInsnNode n, int steps) {
        while (n!=null && steps>0) {
            n=n.getPrevious();
            if (n!=null && n.getOpcode()>=0) steps--;
        }
        return n;
    }

    static boolean srCall(AbstractInsnNode n, String name) {
        return n instanceof MethodInsnNode && SR.equals(((MethodInsnNode)n).owner)
                && name.equals(((MethodInsnNode)n).name);
    }

    private static int resolution(MethodNode m) {
        int count = 0;
        for (AbstractInsnNode n : m.instructions.toArray()) {
            if (n.getOpcode() != DDIV) continue;
            InsnList l = new InsnList();
            if (count++ == 0) {
                // Stack ends in the vanilla double divisor. Read the raw option to distinguish Auto.
                l.add(new VarInsnNode(ALOAD, 1));
                l.add(new FieldInsnNode(GETFIELD, MC, "field_71474_y", "Lnet/minecraft/client/settings/GameSettings;"));
                l.add(new FieldInsnNode(GETFIELD, "net/minecraft/client/settings/GameSettings", FIELD, "I"));
                l.add(new VarInsnNode(ILOAD, 2));
                l.add(new VarInsnNode(ILOAD, 3));
                l.add(hook("quarters", "(DIII)I"));
                l.add(new VarInsnNode(ALOAD, 0));
                l.add(new InsnNode(SWAP));
                l.add(new FieldInsnNode(PUTFIELD, SR, Q, "I"));
            } else l.add(new InsnNode(POP2));
            l.add(new VarInsnNode(ALOAD, 0));
            l.add(new FieldInsnNode(GETFIELD, SR, Q, "I"));
            l.add(pixels("factor", "(I)F"));
            l.add(new InsnNode(F2D));
            m.instructions.insertBefore(n, l);
        }
        return count;
    }

    private static int slider(MethodNode m) {
        if (!m.name.startsWith("lambda$general$")) return 0;
        InsnList l = m.instructions;
        for (AbstractInsnNode n : l.toArray()) {
            if (n instanceof FieldInsnNode && FIELD.equals(((FieldInsnNode)n).name)) {
                if (n.getOpcode() == PUTFIELD) l.insertBefore(n, hook("select", "(I)I"));
                else l.insert(n, hook("position", "(I)I"));
                return 1;
            }
            if (n instanceof MethodInsnNode && "guiScale".equals(((MethodInsnNode)n).name)) {
                // Slider constructor arguments are option, min, max, step, formatter.
                AbstractInsnNode step = n.getPrevious();
                if (step.getOpcode() != ICONST_1) return 0;
                for (String field : new String[]{"field_71443_c", "field_71440_d"}) {
                    l.insertBefore(step, new MethodInsnNode(INVOKESTATIC, MC, "func_71410_x", "()L" + MC + ";", false));
                    l.insertBefore(step, new FieldInsnNode(GETFIELD, MC, field, "I"));
                }
                l.insertBefore(step, hook("maximum", "(III)I"));
                return 1;
            }
        }
        return 0;
    }
}
