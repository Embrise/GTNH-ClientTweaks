package gtnhclienttweaks;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

public final class ScalePatch implements IClassTransformer {
    private static final String SR = "net/minecraft/client/gui/ScaledResolution";
    private static final String MC = "net/minecraft/client/Minecraft";
    private static final String Q = "fractionalGui$quarters";
    private static final String OPTIONS = "me.jellysquid.mods.sodium.client.gui.";
    private static final String FIELD = "field_74335_Z";

    private static MethodInsnNode hook(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, "gtnhclienttweaks/Scale", name, desc, false);
    }

    public byte[] transform(String name, String target, byte[] bytes) {
        if (bytes == null || target == null) return bytes;
        int kind;
        switch (target) {
            case "betterquesting.api2.client.gui.resources.textures.SlicedTexture": kind = 5; break;
            case "net.minecraft.client.gui.ScaledResolution": kind = 0; break;
            case OPTIONS + "SodiumGameOptionPages": kind = 1; break;
            case OPTIONS + "options.control.ControlValueFormatter": kind = 2; break;
            case "com.gtnewhorizons.angelica.hudcaching.HUDCaching": kind = 4; break;
            case "me.flashyreese.mods.reeses_sodium_options.client.gui.frame.AbstractFrame":
            case "com.gtnewhorizons.modularui.api.drawable.GuiHelper":
            case "codechicken.nei.scroll.GuiHelper":
            case "betterquesting.api.utils.RenderUtils":
            case "net.coderbot.iris.gui.GuiUtil": kind = 3; break;
            default: return bytes;
        }
        ClassNode c = new ClassNode();
        new ClassReader(bytes).accept(c, 0);
        int changes = 0;
        for (MethodNode m : c.methods) {
            if (kind == 5 && m.name.equals("addTexturedQuad")) {
                for (AbstractInsnNode n : m.instructions.toArray()) if (n.getOpcode() == FMUL
                        && n.getPrevious() instanceof LdcInsnNode
                        && Float.valueOf(1f/256).equals(((LdcInsnNode)n.getPrevious()).cst)) {
                    InsnList inset = new InsnList();
                    inset.add(new LdcInsnNode(changes < 2 ? 1f : -1f));
                    inset.add(hook("inset","(FF)F"));
                    m.instructions.insert(n,inset);
                    changes++;
                }
            } else if (kind == 0 && m.name.equals("<init>") && m.desc.equals("(L" + MC + ";II)V")) {
                c.fields.add(new FieldNode(ACC_PUBLIC | ACC_FINAL | ACC_SYNTHETIC, Q, "I", null, null));
                changes += resolution(m);
            } else if (kind == 1) changes += slider(m);
            else if (kind == 2 && m.name.startsWith("lambda$guiScale$") && m.desc.equals("(I)Ljava/lang/String;")) {
                for (AbstractInsnNode n : m.instructions.toArray()) if (n.getOpcode() == ARETURN) {
                    m.instructions.insertBefore(n, new VarInsnNode(ILOAD, 0));
                    m.instructions.insertBefore(n, hook("label", "(Ljava/lang/String;I)Ljava/lang/String;"));
                    changes++;
                }
            } else if (kind == 3) changes += clip(m);
            else if (kind == 4 && m.name.equals("resolution")) {
                // The HUD cache must distinguish 3x from 3.5x even though both save guiScale=3.
                for (AbstractInsnNode n : m.instructions.toArray()) {
                    if (n.getOpcode() == GETFIELD && FIELD.equals(((FieldInsnNode)n).name)) {
                        m.instructions.insert(n, hook("position", "(I)I"));
                        changes++;
                    }
                }
            }
        }
        if (kind == 5 && changes != 4) return bytes;
        System.out.println("[GTNH-ClientTweaks] " + target + " patches=" + changes);
        if (changes == 0 || kind == 1 && changes != 3 || kind == 0 && changes != 2)
            throw new IllegalStateException("Unsupported GTNH client class: " + target);
        // All hooks preserve the stack types at existing branch boundaries.
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        c.accept(writer);
        return writer.toByteArray();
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
            l.add(hook("factor", "(I)F"));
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

    // Only convert the local scale used to compute GL scissor rectangles.
    private static int clip(MethodNode m) {
        InsnList l = m.instructions;
        AbstractInsnNode get = null, end = null;
        for (AbstractInsnNode n : l.toArray()) if (n instanceof MethodInsnNode) {
            MethodInsnNode call = (MethodInsnNode)n;
            if (call.owner.equals(SR) && call.name.equals("func_78325_e")) get = n;
            if (call.name.equals("glScissor") && get != null) { end = n; break; }
        }
        if (end == null) return 0;
        AbstractInsnNode store = get.getNext();
        l.set(get, new FieldInsnNode(GETFIELD, SR, Q, "I"));
        if (store.getOpcode() == I2D) {
            l.insertBefore(store, hook("factor", "(I)F"));
            l.set(store, new InsnNode(F2D));
            return 1;
        }
        if (store.getOpcode() != ISTORE) throw new IllegalStateException(m.name);
        int edits = 0;
        for (AbstractInsnNode n = store; n != end; n = n.getNext()) {
            if (n.getOpcode() != ILOAD || ((VarInsnNode)n).var != ((VarInsnNode)store).var) continue;
            AbstractInsnNode op = n.getNext();
            if (op.getOpcode() == IMUL) l.set(op, hook("pixels", "(II)I"));
            else if (op.getOpcode() == I2F) l.set(op, hook("factor", "(I)F"));
            else throw new IllegalStateException(m.name + " unexpected scale use");
            edits++;
        }
        return edits;
    }
}
