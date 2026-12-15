package gtnhclienttweaks.scale;

import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

import static gtnhclienttweaks.scale.ScaleInstructions.*;

final class RenderPatch {
    // Require both the physical and logical passes in each loading method.
    static boolean loadingScreen(ClassNode c) {
        boolean setup = false, progress = false;
        for (MethodNode m : c.methods) {
            if (m.name.equals("func_73722_d") && m.desc.equals("(Ljava/lang/String;)V")) {
                if (!loading(m, false) || projection(m) != 1) return false;
                setup = true;
            } else if (m.name.equals("func_73718_a") && m.desc.equals("(I)V")) {
                if (!loading(m, true) || projection(m) != 1) return false;
                progress = true;
            }
        }
        return setup && progress;
    }

    static boolean overlay(ClassNode c, String method) {
        int count = 0;
        for (MethodNode m : c.methods) if (m.name.equals(method)) count += projection(m);
        return count == 1;
    }

    // Preserve the renderer's GL entry point (vanilla or Angelica) and Z range.
    static int projection(MethodNode m) {
        int count = 0;
        for (AbstractInsnNode n : m.instructions.toArray()) {
            if (!(n instanceof MethodInsnNode) || !((MethodInsnNode)n).name.equals("glOrtho")
                    || !((MethodInsnNode)n).desc.equals("(DDDDDD)V")) continue;
            AbstractInsnNode top = before(n,3);
            AbstractInsnNode height = before(top,1);
            AbstractInsnNode width = before(height,2);
            AbstractInsnNode left = before(width,2);
            if (left==null || top.getOpcode()!=DCONST_0 || left.getOpcode()!=DCONST_0
                    || !srCall(width,"func_78327_c") || !srCall(height,"func_78324_d")
                    || before(width,1).getOpcode()!=ALOAD || before(height,1).getOpcode()!=ALOAD) continue;
            int local = ((VarInsnNode)before(width,1)).var;
            if (local != ((VarInsnNode)before(height,1)).var) continue;
            for (AbstractInsnNode edge : new AbstractInsnNode[]{left,width,height,top}) {
                InsnList bias = new InsnList();
                bias.add(new VarInsnNode(ALOAD,local));
                bias.add(new FieldInsnNode(GETFIELD,SR,Q,"I"));
                bias.add(pixels("limit","(DI)D"));
                m.instructions.insert(edge,bias);
            }
            count++;
        }
        return count;
    }

    // Only rewrite a factor consumed exclusively by the two output dimensions.
    private static boolean loading(MethodNode m, boolean framebuffer) {
        for (AbstractInsnNode n : m.instructions.toArray()) {
            if (!srCall(n,"func_78325_e") || next(n).getOpcode()!=ISTORE) continue;
            int local = ((VarInsnNode)next(n)).var;
            AbstractInsnNode width = null, height = null;
            for (AbstractInsnNode p=next(n).getNext(); p!=null; p=p.getNext()) {
                if (!(p instanceof VarInsnNode) || ((VarInsnNode)p).var!=local) continue;
                if (p.getOpcode()==ISTORE || p.getOpcode()==ASTORE) break;
                if (p.getOpcode()!=ILOAD || next(p).getOpcode()!=IMUL || height!=null) return false;
                if (width==null) width=next(p);
                else height=next(p);
            }
            if (height==null) continue;
            if (framebuffer) {
                AbstractInsnNode draw = next(height);
                if (!(draw instanceof MethodInsnNode)) return false;
                MethodInsnNode call = (MethodInsnNode)draw;
                if (!call.owner.equals("net/minecraft/client/shader/Framebuffer")
                        || !call.name.equals("func_147615_c") || !call.desc.equals("(II)V")) return false;
            } else if (!srCall(before(width,2),"func_78326_a") || !srCall(before(height,2),"func_78328_b")) {
                return false;
            }
            m.instructions.set(n,new FieldInsnNode(GETFIELD,SR,Q,"I"));
            m.instructions.set(width,pixels("outputWidth","(II)I"));
            m.instructions.set(height,pixels("outputHeight","(II)I"));
            return true;
        }
        return false;
    }
}
