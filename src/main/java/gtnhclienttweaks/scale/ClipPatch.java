package gtnhclienttweaks.scale;

import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

import static gtnhclienttweaks.scale.ScaleInstructions.*;

final class ClipPatch {
    static boolean apply(ClassNode c) {
        int changes = 0;
        for (MethodNode m : c.methods) {
            int edits = clip(m, c.name);
            if (edits < 0) return false;
            changes += edits;
        }
        return changes > 0;
    }

    // Only convert the local scale used to compute GL scissor rectangles.
    private static int clip(MethodNode m, String owner) {
        InsnList l = m.instructions;
        AbstractInsnNode get = null, end = null;
        for (AbstractInsnNode n : l.toArray()) if (n instanceof MethodInsnNode) {
            MethodInsnNode call = (MethodInsnNode)n;
            if (call.owner.equals(SR) && call.name.equals("func_78325_e")) get = n;
            if (call.name.equals("glScissor") && get != null) { end = n; break; }
        }
        if (end == null) return 0;
        AbstractInsnNode store = next(get);
        l.set(get, new FieldInsnNode(GETFIELD, SR, Q, "I"));
        if (store.getOpcode() == I2D) {
            l.insertBefore(store, pixels("factor", "(I)F"));
            l.set(store, new InsnNode(F2D));
            return 1;
        }
        if (store.getOpcode() != ISTORE) return -1;
        boolean rect = m.name.equals("applyScissor") && m.desc.equals("(IIII)V")
                && (m.access & ACC_STATIC) != 0;
        boolean modular = owner.startsWith("com/gtnewhorizons/modularui/");
        int edits = 0, axes = 0;
        for (AbstractInsnNode n = store; n != end; n = n.getNext()) {
            if (n.getOpcode() != ILOAD || ((VarInsnNode)n).var != ((VarInsnNode)store).var) continue;
            AbstractInsnNode op = next(n);
            if (rect) {
                if (op.getOpcode() != IMUL) return -1;
                int axis = rectangleAxis(l, n, op, modular);
                if (axis < 0 || (axes & (1 << axis)) != 0) return -1;
                axes |= 1 << axis;
            } else if (op.getOpcode() == IMUL) l.set(op, pixels("pixels", "(II)I"));
            else if (op.getOpcode() == I2F) l.set(op, pixels("factor", "(I)F"));
            else return -1;
            edits++;
        }
        return edits == 0 || (rect && axes != 15) ? -1 : edits;
    }

    // applyScissor(x, y, width, height). Match operands, independent of evaluation order.
    private static int rectangleAxis(InsnList l, AbstractInsnNode scale, AbstractInsnNode op, boolean modular) {
        AbstractInsnNode value = before(scale, 1);
        if (value == null) return -1;
        if (value.getOpcode() == IADD && !modular && load(before(value, 2), 1) && load(before(value, 1), 3)) {
            l.set(op, pixels("pixels", "(II)I")); // NEI subtracts y + h from displayHeight.
            return 1;
        }
        if (load(value, 0)) {
            l.set(op, pixels("pixels", "(II)I"));
            return 0;
        }
        if (load(value, 2) || load(value, 3)) {
            int axis = ((VarInsnNode)value).var;
            l.insertBefore(op, new VarInsnNode(ILOAD, axis - 2));
            l.set(op, pixels("span", "(III)I"));
            return axis;
        }
        if (modular && value.getOpcode() == ILOAD && ((VarInsnNode)value).var > 3) {
            l.insertBefore(op, new VarInsnNode(ILOAD, 1));
            l.insertBefore(op, new VarInsnNode(ILOAD, 3));
            l.set(op, pixels("bottom", "(IIII)I"));
            return 1;
        }
        return -1;
    }

    private static boolean load(AbstractInsnNode n, int index) {
        return n != null && n.getOpcode() == ILOAD && ((VarInsnNode)n).var == index;
    }
}
