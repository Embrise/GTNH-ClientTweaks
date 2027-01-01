package gtnhclienttweaks.scale;

import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Shared instruction matching for the resolution, clipping and rendering patches. */
final class ScaleInstructions {
    private ScaleInstructions() {}

    static final String SR = "net/minecraft/client/gui/ScaledResolution";
    static final String HALVES = "ct$scaleHalves";

    static FieldInsnNode readScale() {
        return new FieldInsnNode(GETFIELD, SR, HALVES, "I");
    }

    static MethodInsnNode pixels(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, "gtnhclienttweaks/scale/GuiPixels", name, desc, false);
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
}
