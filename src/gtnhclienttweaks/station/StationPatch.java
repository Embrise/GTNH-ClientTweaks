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
        boolean ok = SORT.equals(target) ? hideStorageButtons(c) : installPanel(c);
        if (!ok) {
            System.err.println("[GTNH-ClientTweaks] Unsupported class " + target);
            return bytes;
        }
        ClassWriter out = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        c.accept(out);
        System.out.println("[GTNH-ClientTweaks] Applied " + target);
        return out.toByteArray();
    }

    // BogoSorter still creates its normal slot group. Only the optional position
    // setter is null, so ButtonHandler skips making this group's two buttons.
    private static boolean hideStorageButtons(ClassNode c) {
        for (MethodNode m:c.methods) {
            if (!m.desc.startsWith("(Ltconstruct/tools/inventory/CraftingStationContainer;")) continue;
            for (AbstractInsnNode n:m.instructions.toArray()) {
                if (n instanceof MethodInsnNode && ((MethodInsnNode)n).name.equals("buttonPosSetter")) {
                    org.objectweb.asm.Type setter = org.objectweb.asm.Type.getArgumentTypes(((MethodInsnNode)n).desc)[0];
                    m.instructions.insertBefore(n,new MethodInsnNode(INVOKESTATIC,"gtnhclienttweaks/station/Layout",
                        "storageButtons","(Ljava/lang/Object;)Ljava/lang/Object;",false));
                    m.instructions.insertBefore(n,new TypeInsnNode(CHECKCAST,setter.getInternalName()));
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean installPanel(ClassNode c) {
        ClassNode template = new ClassNode();
        try (InputStream in=StationPatch.class.getResourceAsStream("/station.bin")) {
            if (in==null) return false;
            new ClassReader(in).accept(template,ClassReader.SKIP_DEBUG);
        } catch (IOException e) { throw new IllegalStateException(e); }
        Set<String> names = new HashSet<>();
        for (MethodNode m:template.methods) if (m.name.startsWith("ct$") && !m.name.equals("ct$create")) names.add(m.name.substring(3)+m.desc);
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
