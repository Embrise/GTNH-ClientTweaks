package gtnhclienttweaks.station;

import java.io.*;
import java.util.*;
import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

public final class StationPatch implements IClassTransformer {
    private static final String GUI = "tconstruct.tools.gui.CraftingStationGui";
    private static final String SORT = "com.cleanroommc.bogosorter.compat.DefaultCompat";
    private static final String POS = "com/cleanroommc/bogosorter/api/IButtonPos";
    private static final String SETTER = "(Lcom/cleanroommc/bogosorter/api/ISlotGroup;L" + POS + ";)V";

    public byte[] transform(String raw, String target, byte[] bytes) {
        if (bytes == null || (!GUI.equals(target) && !SORT.equals(target))) return bytes;
        ClassNode c = new ClassNode();
        new ClassReader(bytes).accept(c, 0);
        boolean ok = SORT.equals(target) ? positionStorageButtons(c) : installPanel(c);
        if (!ok) {
            System.err.println("[GTNH-ClientTweaks] Unsupported class " + target);
            return bytes;
        }
        ClassWriter out = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        c.accept(out);
        System.out.println("[GTNH-ClientTweaks] Applied " + target);
        return out.toByteArray();
    }

    // Follow only the station's setter lambda. Keep the original body for vanilla layouts.
    private static boolean positionStorageButtons(ClassNode c) {
        for (MethodNode m : c.methods) {
            if (!m.desc.startsWith("(Ltconstruct/tools/inventory/CraftingStationContainer;")) continue;
            for (AbstractInsnNode n : m.instructions.toArray()) {
                if (!(n instanceof InvokeDynamicInsnNode factory) || !factory.name.equals("setButtonPos")
                        || factory.bsmArgs.length < 2 || !(factory.bsmArgs[1] instanceof Handle target)) continue;
                if (!target.getOwner().equals(c.name) || target.getTag() != H_INVOKESTATIC
                        || !target.getDesc().equals(SETTER)) continue;
                for (MethodNode setter : c.methods) if (setter.name.equals(target.getName())
                        && setter.desc.equals(target.getDesc()) && (setter.access & ACC_STATIC) != 0) {
                    installSetter(setter);
                    return true;
                }
            }
        }
        return false;
    }

    private static void installSetter(MethodNode setter) {
        String buttons = "gtnhclienttweaks/station/StorageButtons";
        MethodNode hook = new MethodNode();
        Label original = new Label();
        hook.visitMethodInsn(INVOKESTATIC, buttons, "current", "()L"+buttons+";", false);
        hook.visitVarInsn(ASTORE, 2);
        hook.visitVarInsn(ALOAD, 2);
        hook.visitJumpInsn(IFNULL, original);
        Label positioned = new Label();
        hook.visitVarInsn(ALOAD, 2);
        hook.visitFieldInsn(GETFIELD, buttons, "vertical", "Z");
        hook.visitJumpInsn(IFEQ, positioned);
        hook.visitVarInsn(ALOAD, 1);
        hook.visitMethodInsn(INVOKEINTERFACE, POS, "setVertical", "()V", true);
        hook.visitLabel(positioned);
        hook.visitFrame(F_APPEND, 1, new Object[]{buttons}, 0, null);
        hook.visitVarInsn(ALOAD, 1);
        hook.visitVarInsn(ALOAD, 2);
        hook.visitFieldInsn(GETFIELD, buttons, "enabled", "Z");
        hook.visitMethodInsn(INVOKEINTERFACE, POS, "setEnabled", "(Z)V", true);
        hook.visitVarInsn(ALOAD, 1);
        hook.visitVarInsn(ALOAD, 2);
        hook.visitFieldInsn(GETFIELD, buttons, "x", "I");
        hook.visitVarInsn(ALOAD, 2);
        hook.visitFieldInsn(GETFIELD, buttons, "y", "I");
        hook.visitMethodInsn(INVOKEINTERFACE, POS, "setPos", "(II)V", true);
        hook.visitInsn(RETURN);
        hook.visitLabel(original);
        hook.visitFrame(F_CHOP, 1, null, 0, null);
        setter.instructions.insert(hook.instructions);
    }

    private static boolean installPanel(ClassNode target) {
        ClassNode template = new ClassNode();
        try (InputStream in = StationPatch.class.getResourceAsStream("/station.bin")) {
            if (in == null) return false;
            new ClassReader(in).accept(template, ClassReader.SKIP_DEBUG);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }

        // A hook is a ct$ method paired with a native declaration in the template.
        // Redirect only the original GUI's calls, so the hook can still delegate to TConstruct.
        Set<String> hooks = new HashSet<>();
        for (MethodNode method : template.methods) {
            if ((method.access & ACC_NATIVE) == 0) continue;
            if (template.methods.stream().anyMatch(hook -> hook.name.equals("ct$" + method.name)
                    && hook.desc.equals(method.desc))) hooks.add(method.name + method.desc);
        }
        Set<String> matched = new HashSet<>();
        String layout = target.name + "$ChestLayout";
        String constructor = null;
        for (MethodNode method : target.methods) {
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode call)) continue;
                // Fit only the translated inventory name, leaving the station's own title alone.
                if (method.name.equals("func_146979_b") && call.name.equals("func_74838_a")
                        && call.desc.equals("(Ljava/lang/String;)Ljava/lang/String;")
                        && call.getPrevious() instanceof MethodInsnNode name && name.name.equals("func_145825_b")) {
                    InsnList fit = new InsnList();
                    fit.add(new VarInsnNode(ALOAD, 0));
                    fit.add(new InsnNode(SWAP));
                    fit.add(new MethodInsnNode(INVOKESPECIAL, target.name, "ct$fitTitle", call.desc, false));
                    method.instructions.insert(call, fit);
                }
                if (call.owner.equals(layout) && call.name.equals("<init>")) constructor = call.desc;
                if (!call.owner.equals(target.name) || !hooks.contains(call.name + call.desc)) continue;
                matched.add(call.name + call.desc);
                call.name = "ct$" + call.name;
                call.setOpcode(INVOKESPECIAL);
            }
        }
        if (hooks.isEmpty() || !matched.equals(hooks) || constructor == null) return false;

        // javac adds an inaccessible marker parameter to ChestLayout's constructor.
        // Check the entire signature before replacing the template's Object placeholder.
        String marker = "L" + target.name + "$1;";
        if (!constructor.endsWith(marker + ")V")) return false;
        String expected = constructor.replace(marker, "Ljava/lang/Object;");
        target.interfaces.addAll(template.interfaces);
        for (FieldNode field : template.fields) if (field.name.startsWith("ct$")) target.fields.add(field);
        for (MethodNode method : template.methods) {
            if (!method.name.startsWith("ct$")) continue;
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode call)
                        || !call.owner.equals(layout) || !call.name.equals("<init>")) continue;
                if (!call.desc.equals(expected)) return false;
                call.desc = constructor;
            }
            target.methods.add(method);
        }
        return true;
    }
}
