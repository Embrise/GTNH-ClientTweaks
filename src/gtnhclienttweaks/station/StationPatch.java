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

    public byte[] transform(String raw, String target, byte[] bytes) {
        if (bytes==null || (!GUI.equals(target) && !SORT.equals(target))) return bytes;
        ClassNode c = new ClassNode();
        new ClassReader(bytes).accept(c,0);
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
        for (MethodNode m:c.methods) {
            if (!m.desc.startsWith("(Ltconstruct/tools/inventory/CraftingStationContainer;")) continue;
            for (AbstractInsnNode n:m.instructions.toArray()) {
                if (!(n instanceof InvokeDynamicInsnNode)) continue;
                InvokeDynamicInsnNode factory = (InvokeDynamicInsnNode)n;
                if (!factory.name.equals("setButtonPos") || factory.bsmArgs.length<2
                        || !(factory.bsmArgs[1] instanceof Handle)) continue;
                Handle target = (Handle)factory.bsmArgs[1];
                if (!target.getOwner().equals(c.name) || target.getTag()!=H_INVOKESTATIC) continue;
                for (MethodNode setter:c.methods) if (setter.name.equals(target.getName())
                        && setter.desc.equals("(Lcom/cleanroommc/bogosorter/api/ISlotGroup;Lcom/cleanroommc/bogosorter/api/IButtonPos;)V")) {
                    installSetter(setter);
                    return true;
                }
            }
        }
        return false;
    }

    private static void installSetter(MethodNode setter) {
        String buttons = "gtnhclienttweaks/station/StorageButtons";
        String pos = "com/cleanroommc/bogosorter/api/IButtonPos";
        MethodNode hook = new MethodNode();
        Label original = new Label();
        hook.visitMethodInsn(INVOKESTATIC,buttons,"current","()L"+buttons+";",false);
        hook.visitVarInsn(ASTORE,2);
        hook.visitVarInsn(ALOAD,2);
        hook.visitJumpInsn(IFNULL,original);
        Label positioned = new Label();
        hook.visitVarInsn(ALOAD,2);
        hook.visitFieldInsn(GETFIELD,buttons,"vertical","Z");
        hook.visitJumpInsn(IFEQ,positioned);
        hook.visitVarInsn(ALOAD,1);
        hook.visitMethodInsn(INVOKEINTERFACE,pos,"setVertical","()V",true);
        hook.visitLabel(positioned);
        hook.visitFrame(F_APPEND,1,new Object[]{buttons},0,null);
        hook.visitVarInsn(ALOAD,1);
        hook.visitVarInsn(ALOAD,2);
        hook.visitFieldInsn(GETFIELD,buttons,"enabled","Z");
        hook.visitMethodInsn(INVOKEINTERFACE,pos,"setEnabled","(Z)V",true);
        hook.visitVarInsn(ALOAD,1);
        hook.visitVarInsn(ALOAD,2);
        hook.visitFieldInsn(GETFIELD,buttons,"x","I");
        hook.visitVarInsn(ALOAD,2);
        hook.visitFieldInsn(GETFIELD,buttons,"y","I");
        hook.visitMethodInsn(INVOKEINTERFACE,pos,"setPos","(II)V",true);
        hook.visitInsn(RETURN);
        hook.visitLabel(original);
        hook.visitFrame(F_CHOP,1,null,0,null);
        setter.instructions.insert(hook.instructions);
    }

    private static boolean installPanel(ClassNode c) {
        ClassNode template = new ClassNode();
        try (InputStream in=StationPatch.class.getResourceAsStream("/station.bin")) {
            if (in==null) return false;
            new ClassReader(in).accept(template,ClassReader.SKIP_DEBUG);
        } catch (IOException e) { throw new IllegalStateException(e); }
        Set<String> names = new HashSet<>();
        c.interfaces.addAll(template.interfaces);
        for (MethodNode m:template.methods) if (m.name.startsWith("ct$") && !m.name.equals("ct$create")
                && !m.name.equals("ct$storageButtons")) names.add(m.name.substring(3)+m.desc);
        Set<String> matched = new HashSet<>();
        MethodNode create = null;
        for (MethodNode m:c.methods) {
            if (m.name.equals("createLShapedLayout")) create=m;
            for (AbstractInsnNode n:m.instructions.toArray()) {
                if (!(n instanceof MethodInsnNode)) continue;
                MethodInsnNode call=(MethodInsnNode)n;
                if (call.owner.equals(c.name) && names.contains(call.name+call.desc)) {
                    matched.add(call.name+call.desc);
                    call.name="ct$"+call.name;
                    call.setOpcode(INVOKESPECIAL);
                }
            }
        }
        if (create==null || names.size()!=6 || !matched.equals(names)) return false;
        // Use TConstruct's synthetic constructor so its visibility and slider logic
        // see both fixed zones as one prefix and the full right wing as the viewport.
        String ctor=null;
        for (AbstractInsnNode n:create.instructions.toArray()) if (n instanceof MethodInsnNode) {
            MethodInsnNode call=(MethodInsnNode)n;
            if (call.owner.equals(c.name+"$ChestLayout") && call.name.equals("<init>")) ctor=call.desc;
        }
        if (ctor==null || !ctor.endsWith("L"+c.name+"$1;)V")) return false;
        for (FieldNode f:template.fields) if (f.name.startsWith("ct$")) c.fields.add(f);
        for (MethodNode m:template.methods) if (m.name.startsWith("ct$")) {
            for (AbstractInsnNode n:m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                MethodInsnNode call=(MethodInsnNode)n;
                if (call.owner.equals(c.name+"$ChestLayout") && call.name.equals("<init>")) {
                    if (!call.desc.equals(ctor.replace("L"+c.name+"$1;","Ljava/lang/Object;"))) return false;
                    call.desc=ctor;
                }
            }
            c.methods.add(m);
        }
        return true;
    }
}
