package gtnhclienttweaks.scale;

import java.util.*;
import org.objectweb.asm.tree.*;
import static gtnhclienttweaks.scale.ScaleInstructions.*;
import static org.objectweb.asm.Opcodes.*;

/** Integer GUI-to-framebuffer conversions used by GTNH 2.9 mods. Keep each mod's
 * GL entry point, clipping stack and all non-clipping uses of its scale intact. */
final class ModClipPatch {
    private static final String GUIDE = "com.hfstudio.guidenh.guide.";
    private static final String DISPLAY = GUIDE + "internal.util.DisplayScale";
    private static final Map<String, String> METHODS = new HashMap<>();
    static {
        METHODS.put("serverutils.lib.gui.GuiHelper$Scissor", "scissor");
        METHODS.put("appeng.client.gui.implementations.GuiStorageReshuffle", "drawReshuffleContent");
        METHODS.put("com.enderio.core.client.gui.widget.GuiScrollableList", "drawScreen");
        METHODS.put("com.gtnewhorizon.structurelib.gui.GuiScrollableList", "drawScreen");
        METHODS.put("com.gtnewhorizon.structurelib.GuiEditRegistryConfig$EntriesList", "func_148128_a");
        METHODS.put("com.creativemd.creativecore.common.gui.controls.GuiScrollBox", "drawControl");
        METHODS.put("com.creativemd.littletiles.common.gui.controls.GuiTileViewer", "drawControl");
        METHODS.put("com.gitlab.cdagaming.unilib.utils.gui.RenderUtils", "applyScissor");
        METHODS.put("detrav.gui.DetravScannerGUI", "func_73863_a");
        METHODS.put("journeymap.client.ui.waypoint.DimensionPickerPopup$EntryButton", "drawPartialScrollable");
        METHODS.put("lumien.randomthings.Client.GUI.Elements.GuiSlotPlayerList", "drawSlot");
        METHODS.put("lumien.randomthings.Client.RenderUtils", "fillAreaWithIcon");
        METHODS.put("mcp.mobius.opis.gui.widgets.LayoutCropping", "draw");
        METHODS.put("mcp.mobius.waila.gui.widgets.LayoutCropping", "draw");
        METHODS.put("mcp.mobius.waila.overlay.EntityIconRenderer", "render");
        METHODS.put("mrtjp.core.gui.ClipNode", "mrtjp$core$gui$ClipNode$$onChildPredraw");
        METHODS.put("net.malisis.core.client.gui.GuiRenderer", "startClipping");
        METHODS.put("shedar.mods.ic2.nuclearcontrol.gui.controls.GuiHowlerAlarmListBox", "func_146112_a");
        METHODS.put("shedar.mods.ic2.nuclearcontrol.gui.controls.GuiScrollableList", "setScissor");
        METHODS.put(DISPLAY, "refreshIfNeeded");
        METHODS.put(GUIDE + "internal.GuideScreen", "pushGuiScissor");
        METHODS.put(GUIDE + "internal.GuideScreenContextMenu", "pushScissor");
        METHODS.put(GUIDE + "internal.editor.SceneEditorScreen", "beginScissor");
        METHODS.put(GUIDE + "internal.editor.autocomplete.ui.AutocompletePopup", "pushScissor");
        METHODS.put(GUIDE + "internal.editor.gui.SceneEditorMultilineTextArea", "draw");
        METHODS.put(GUIDE + "internal.editor.guide.GuideScreenEditorContextMenu", "pushScissor");
        METHODS.put(GUIDE + "internal.home.HomePageController", "pushScissor");
        METHODS.put(GUIDE + "internal.screen.GuideNavBar", "setScissor");
        METHODS.put(GUIDE + "render.VanillaRenderContext", "applyScissor");
        METHODS.put(GUIDE + "scene.GuidebookLevelRenderer", "render");
        METHODS.put("com.hfstudio.guidenh.integration.neicustomdiagram.NeiCustomDiagramBridge", "applyAbsoluteGuiScissor");
    }

    static boolean targets(String name) { return METHODS.containsKey(name); }

    static boolean apply(ClassNode c) {
        String name = c.name.replace('/', '.');
        String method = METHODS.get(name);
        for (MethodNode m : c.methods) {
            if (!m.name.equals(method)) continue;
            // Each half step shares its raw option with the preceding integer. Invalidate cached logical dimensions on a switch.
            if (name.equals(DISPLAY)) {
                int keys = 0;
                for (AbstractInsnNode n : m.instructions.toArray()) {
                    if (n.getOpcode() == GETFIELD && ((FieldInsnNode)n).name.equals("field_74335_Z")) {
                        m.instructions.insert(n, new MethodInsnNode(INVOKESTATIC,
                                "gtnhclienttweaks/scale/Scale", "position", "(I)I", false));
                        keys++;
                    }
                }
                return keys == 1;
            }
            MethodInsnNode clip = null, viewport = null;
            for (AbstractInsnNode n : m.instructions.toArray()) {
                if (n.getOpcode() != INVOKESTATIC) continue;
                MethodInsnNode call = (MethodInsnNode)n;
                if (!call.desc.equals("(IIII)V")) continue;
                if (call.name.equals("glScissor")) {
                    if (clip != null) return false;
                    clip = call;
                }
                if (clip != null && call.name.equals("glViewport")) viewport = call;
            }
            if (clip == null) continue;
            if (name.endsWith(".GuiRenderer") && !ignoreScale(c)) return false;
            return rectangle(m, name, clip, viewport);
        }
        return false;
    }

    // Malisis uses physical scissors in ignoreScale mode. Its modelview must
    // undo the same scale that the GUI projection applied.
    private static boolean ignoreScale(ClassNode c) {
        int count = 0;
        for (MethodNode m : c.methods) if (m.name.equals("prepare")) {
            for (AbstractInsnNode n : m.instructions.toArray()) {
                if (n.getOpcode() != GETFIELD || !((FieldInsnNode)n).name.equals("scaleFactor")
                        || next(n).getOpcode() != I2F || next(next(n)).getOpcode() != FDIV) continue;
                m.instructions.set(next(n), pixels("factor", "(I)F"));
                m.instructions.insert(n, pixels("current", "(I)I"));
                count++;
            }
        }
        return count == 2;
    }

    private static boolean rectangle(MethodNode m, String name, MethodInsnNode clip, MethodInsnNode viewport) {
        InsnList code = m.instructions;
        boolean scene = name.endsWith(".GuidebookLevelRenderer");
        if (scene && viewport == null) return false;
        boolean parameter = name.endsWith(".GuideNavBar") && (m.access & ACC_STATIC) != 0
                && m.desc.equals("(Lnet/minecraft/client/Minecraft;IIIII)V");
        int scale = parameter ? 5 : -1;
        AbstractInsnNode source = null;
        List<AbstractInsnNode> products = new ArrayList<>();
        for (AbstractInsnNode n = code.getFirst(); n != (scene ? viewport : clip); n = n.getNext()) {
            if (n == null) return false;
            boolean direct = srCall(n, "func_78325_e");
            if (direct && name.endsWith(".EntityIconRenderer")) {
                // Waila also multiplies by its own floating-point overlay zoom.
                if (next(n).getOpcode() != I2F || next(next(n)).getOpcode() != GETSTATIC
                        || !((FieldInsnNode)next(next(n))).name.equals("scale")
                        || next(next(next(n))).getOpcode() != FMUL) return false;
                code.set(next(n), pixels("factor", "(I)F"));
                code.set(n, new FieldInsnNode(GETFIELD, SR, Q, "I"));
                return true;
            }
            if (direct || cachedScale(n)) {
                if (next(n).getOpcode() == ISTORE) {
                    if (source != null || parameter) return false;
                    source = n;
                    scale = ((VarInsnNode)next(n)).var;
                    continue;
                }
                if (!direct) return false;
            } else if (n.getOpcode() != ILOAD || ((VarInsnNode)n).var != scale) continue;
            AbstractInsnNode op = next(n);
            if (op.getOpcode() == IMUL || (op.getOpcode() == I2D && products.size() == 1
                    && (name.endsWith("$Scissor") || name.endsWith("$EntriesList")))) products.add(op);
            else return false;
            if (direct) {
                AbstractInsnNode get = new FieldInsnNode(GETFIELD, SR, Q, "I");
                code.set(n, get);
                n = get;
            }
        }

        // LittleTiles also reads the original integer later for its 3D axes.
        // Read the resolution directly at the clip products when it has a local.
        if (srCall(source, "func_78325_e") && before(source, 1).getOpcode() == ALOAD) {
            int sr = ((VarInsnNode)before(source, 1)).var;
            for (AbstractInsnNode op : products) {
                AbstractInsnNode load = before(op, 1);
                if (load.getOpcode() != ILOAD || ((VarInsnNode)load).var != scale) return false;
                code.set(load, new VarInsnNode(ALOAD, sr));
                code.insertBefore(op, new FieldInsnNode(GETFIELD, SR, Q, "I"));
            }
        } else if (source != null) {
            for (AbstractInsnNode n = scene ? viewport : clip; n != null; n = n.getNext()) {
                if (!(n instanceof VarInsnNode) || ((VarInsnNode)n).var != scale) continue;
                if (n.getOpcode() == ILOAD) return false;
                break;
            }
            if (srCall(source, "func_78325_e")) code.set(source, new FieldInsnNode(GETFIELD, SR, Q, "I"));
            else code.insertBefore(next(source), pixels("current", "(I)I"));
        } else if (parameter) {
            for (AbstractInsnNode op : products) code.insertBefore(op, pixels("current", "(I)I"));
        }

        if (scene) return products.size() == 8 && straightLine(products.subList(0, 4))
                && straightLine(products.subList(4, 8)) && standard(m, products.subList(0, 4))
                && standard(m, products.subList(4, 8));
        if (!straightLine(products)) return false;
        return convertRectangle(m, name, clip, products, scale);
    }

    // The extra coordinate locals must not cross a stack map frame.
    private static boolean straightLine(List<AbstractInsnNode> products) {
        if (products.isEmpty()) return false;
        AbstractInsnNode last = products.get(products.size() - 1);
        for (AbstractInsnNode n = products.get(0); n != last; n = n.getNext()) {
            if (n == null || n instanceof FrameNode || n instanceof JumpInsnNode) return false;
        }
        return true;
    }

    private static boolean convertRectangle(MethodNode m, String name, MethodInsnNode clip,
                                            List<AbstractInsnNode> products, int scale) {
        InsnList code = m.instructions;
        if (name.endsWith(".GuiSlotPlayerList") || name.endsWith(".ClipNode")) {
            // displayHeight - top * scale - height * scale
            if (products.size() != 5 || next(products.get(1)).getOpcode() != ISUB
                    || next(products.get(2)).getOpcode() != ISUB) return false;
            int x = anchor(m, products.get(0)), y = anchor(m, products.get(1));
            convert(code, products.get(2), "span", y);
            convert(code, products.get(3), "span", x);
            convert(code, products.get(4), "span", y);
            return true;
        }
        if (name.equals("lumien.randomthings.Client.RenderUtils")) {
            if (products.size() != 3 || next(products.get(0)).getOpcode() != ISUB) return false; // x = 0
            int end = anchor(m, products.get(0));
            convert(code, products.get(1), "pixels", -1);
            convert(code, products.get(2), "spanEndingAt", end);
            return true;
        }
        if (products.size() == 5 && name.startsWith(GUIDE)) {
            // Editor scissors use scaledHeight * scale as the display height.
            AbstractInsnNode height = products.remove(1);
            if (!(before(height,2) instanceof MethodInsnNode)
                    || !((MethodInsnNode)before(height,2)).name.equals("scaledHeight")) return false;
            convert(code, height, "outputHeight", -1);
        }
        if (products.size() != 4) return false;
        if (name.endsWith(".LayoutCropping") || name.startsWith("com.creativemd.")) {
            int x = anchor(m, products.get(0));
            int y = remember(m, products.get(1));
            convert(code, products.get(1), "fromBottom", -1);
            convert(code, products.get(2), "span", x);
            convert(code, products.get(3), "bottomSpan", y);
            return true;
        }
        if (m.name.equals("drawScreen")) Collections.swap(products, 1, 2); // x, width, bottom, height
        if (name.startsWith("com.gitlab.")) {
            // UniLib clamps the two lengths before evaluating the origin. Scale them
            // at the final loads instead so both endpoints are available.
            if (scale < 0) return false;
            for (int i = 0; i < 2; i++) {
                AbstractInsnNode load = before(clip, 2 - i);
                AbstractInsnNode clamp = next(products.get(i));
                if (load.getOpcode() != ILOAD || !(clamp instanceof MethodInsnNode)
                        || !((MethodInsnNode)clamp).name.equals("max") || next(clamp).getOpcode() != ISTORE
                        || ((VarInsnNode)next(clamp)).var != ((VarInsnNode)load).var) return false;
                code.set(products.get(i), new InsnNode(POP));
                InsnNode multiply = new InsnNode(IMUL);
                code.insert(load, multiply);
                code.insert(load, new VarInsnNode(ILOAD, scale));
                products.set(i, multiply);
            }
            Collections.rotate(products, 2);
        }
        return standard(m, products);
    }

    private static boolean cachedScale(AbstractInsnNode n) {
        if (n.getOpcode() == GETFIELD) return ((FieldInsnNode)n).name.equals("scaleFactor")
                && ((FieldInsnNode)n).desc.equals("I");
        if (n.getOpcode() != INVOKESTATIC) return false;
        MethodInsnNode call = (MethodInsnNode)n;
        return call.desc.endsWith(")I") && (call.name.equals("computeGuiScale")
                || (call.name.equals("scaleFactor") && call.owner.equals(DISPLAY.replace('.', '/'))));
    }

    private static boolean standard(MethodNode m, List<AbstractInsnNode> ops) {
        InsnList code = m.instructions;
        int x = anchor(m, ops.get(0));
        AbstractInsnNode y = ops.get(1);
        int end;
        if (y.getOpcode() == I2D) {
            // (int)((scaledHeightD - (top + height)) * scale). Save the exact
            // logical bottom before the subtraction, preserving vanilla truncation.
            AbstractInsnNode sub = before(y, before(y,1).getOpcode() == ILOAD ? 2 : 3);
            if (sub == null || sub.getOpcode() != DSUB || before(sub,1).getOpcode() != I2D
                    || next(y).getOpcode() != DMUL || next(next(y)).getOpcode() != D2I) return false;
            end = m.maxLocals++;
            AbstractInsnNode cast = before(sub,1);
            code.insertBefore(cast, new InsnNode(DUP));
            code.insertBefore(cast, new VarInsnNode(ISTORE, end));
            code.remove(next(next(y)));
            code.remove(next(y));
            convert(code, y, "exactBottom", end);
        } else {
            if (next(y).getOpcode() != ISUB) return false;
            end = anchor(m, y);
        }
        convert(code, ops.get(2), "span", x);
        convert(code, ops.get(3), "spanEndingAt", end);
        return true;
    }

    private static int anchor(MethodNode m, AbstractInsnNode op) {
        int local = remember(m, op);
        convert(m.instructions, op, "pixels", -1);
        return local;
    }

    // Stack is [logical coordinate, integer scale]. Keep the coordinate for
    // the length calculation, without evaluating a mod's getter twice.
    private static int remember(MethodNode m, AbstractInsnNode op) {
        int local = m.maxLocals++;
        m.instructions.insertBefore(op, new InsnNode(DUP2));
        m.instructions.insertBefore(op, new InsnNode(POP));
        m.instructions.insertBefore(op, new VarInsnNode(ISTORE, local));
        return local;
    }

    private static void convert(InsnList code, AbstractInsnNode op, String method, int local) {
        if (local >= 0) code.insertBefore(op, new VarInsnNode(ILOAD, local));
        code.set(op, pixels(method, local < 0 ? "(II)I" : op.getOpcode() == I2D ? "(DII)I" : "(III)I"));
    }
}
