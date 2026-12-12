import gtnhclienttweaks.*;
import tconstruct.tools.gui.*;
import java.awt.Rectangle;
import java.lang.reflect.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import static org.objectweb.asm.Opcodes.*;

public class VerifyStation extends ClassLoader {
    static void check(boolean ok){ if(!ok) throw new AssertionError(); }
    static final String GUI="tconstruct.tools.gui.CraftingStationGui";
    static byte[] read(String name) throws Exception {
        try(java.io.InputStream in=VerifyStation.class.getResourceAsStream("/"+name.replace('.','/')+".class")){
            java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
            byte[] buf=new byte[8192];
            for(int n;(n=in.read(buf))>0;) out.write(buf,0,n);
            return out.toByteArray();
        }
    }
    Class<?> load(byte[] b){return defineClass(null,b,0,b.length);}
    public static void main(String[] args) throws Exception { verifyButtons(); new VerifyStation().test(false); new VerifyStation().test(true); }
    static void verifyButtons() throws Exception {
        check(Panel.plan(459,480,200,0)==null);
        check(Panel.plan(854,480,60,0)==null);
        for(int[] size:new int[][]{{460,320},{552,320},{600,410},{480,300},{640,338},
                {732,386},{854,451},{854,480},{854,500},{1280,676},{2560,1351},{512,320},{960,540},{549,309},{512,271},{480,270},{480,269},{640,360}})
            for(int header:new int[]{0,12})
                for(int count=61;count<=512;count++){
                    int width=size[0], h=size[1];
                    Panel p=Panel.plan(width,h,count,header);
                    if((h-166)/2 < 52+header) { check(p==null); continue; }
                    check((h-166)/2 - 14 - header - p.step >= 20);
                    check((h-166)/2 + p.rows*18 <= h-22);
                    check(p!=null && p.width+12<=width);
                    int extent=p.width+(p.scroll?12:0);
                    check(extent==2*p.centerOffset());
                    int limit=Math.min(8,Math.max(3,(width-408)/36));
                    int top=Math.min(8,((h-166)/2-34-header)/18);
                    int visible=(h-22-(h-166)/2)/18;
                    check(p.leftColumns<=limit);
                    check(p.scroll==(count>(11+2*limit)*top+2*limit*visible));
                    check(p.scroll == (count>p.capacity+p.columns*p.rightRows));
                    check(p.topCount==p.topRows*p.topColumns);
                    check(p.capacity==p.topCount+p.leftColumns*p.rows);
                    check(p.capacity<count);
                    check(p.totalRows==(count-p.capacity+p.columns-1)/p.columns);
                    if(!p.scroll) check(p.rows-p.totalRows>=0 && p.rows-p.totalRows<=1);
                    java.util.BitSet used=new java.util.BitSet();
                    int first=p.capacity+Math.max(0,p.totalRows-p.rightRows)*p.columns;
                    for(int i=0;i<count;i++){
                        if(i>=p.capacity && i<first) continue;
                        int r=p.row(i,first), x=p.slotX(i,first);
                        check(r>=0 && r<p.topRows+p.rows && x>=0 && x+18<=p.width-14);
                        int key=r*p.width+x;
                        check(!used.get(key));
                        used.set(key);
                    }
                }
        for(int count:new int[]{100,144,150,200,216,260,300,360,399,400}) {
            Panel p=Panel.plan(854,500,count,0);
            check(!p.scroll && p.rows==p.totalRows);
            if(count==400) check(p.topRows==6 && p.columns==8 && p.rows==15 && count-p.capacity==118);
            else check(p.capacity+p.rows*p.columns==count);
        }
        check(Panel.plan(480,270,200,0).topRows==1);
        check(Panel.plan(854,451,300,0).leftColumns==8);
        check(Panel.plan(1280,676,512,0).leftColumns==8);
        String target="com.cleanroommc.bogosorter.compat.DefaultCompat";
        byte[] bytes=java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(target.replace('.','_')+".class"));
        byte[] result=new StationPatch().transform(target,target,bytes);
        check(bytes!=result);
        ClassNode c=new ClassNode();
        new ClassReader(result).accept(c,0);
        int changes=0;
        for(MethodNode m:c.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(c.name,m);
            for(AbstractInsnNode n:m.instructions.toArray()) if(n instanceof MethodInsnNode
                    && ((MethodInsnNode)n).name.equals("buttonPosSetter") && n.getPrevious().getOpcode()==ACONST_NULL) {
                check(m.desc.contains("tconstruct/tools/inventory/CraftingStationContainer;"));
                changes++;
            }
        }
        check(changes==1);
    }
    void test(boolean renumber) throws Exception {
        byte[] orig=read(GUI);
        if (renumber) {
            ClassNode input=new ClassNode();
            new ClassReader(orig).accept(input,ClassReader.SKIP_FRAMES);
            for (MethodNode m:input.methods) if (m.name.equals("positionChestSlot")) {
                for (AbstractInsnNode n:m.instructions.toArray())
                    if(n instanceof VarInsnNode && ((VarInsnNode)n).var>=4) ((VarInsnNode)n).var+=2;
                m.maxLocals+=2;
            }
            ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
            input.accept(writer);
            orig=writer.toByteArray();
        }
        byte[] patched=new StationPatch().transform(GUI,GUI,orig);
        check(patched!=orig);
        ClassNode c=new ClassNode();
        new ClassReader(patched).accept(c,0);
        for(MethodNode m:c.methods) new Analyzer<>(new BasicVerifier()).analyze(c.name,m);

        // Execute the patched slot and hit-test methods without starting the GL client.
        ClassWriter w=new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        w.visit(V1_8,ACC_PUBLIC,c.name,null,"java/lang/Object",null);
        for(FieldNode f:c.fields) if(f.name.matches("chestLayout|chestLeft|chestTop|border|slotElement|firstSlotId|slider|ct[$]panel|craftingLeft|chestSlotCount"))
            w.visitField(ACC_PUBLIC|(f.access&ACC_STATIC),f.name,f.desc,null,null).visitEnd();
        w.visitField(ACC_PUBLIC,"field_146295_m","I",null,null).visitEnd();
        for(MethodNode m:c.methods) if(m.name.matches("(ct[$])?(positionChestSlot|intersectsChest|configureChestWidgets)|ct[$]create|score|ceilDiv|fitsVertically")){
            m.access=ACC_PUBLIC|(m.access&ACC_STATIC);
            m.accept(w);
        }
        MethodVisitor init=w.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
        init.visitCode(); init.visitVarInsn(ALOAD,0);
        init.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);
        init.visitInsn(RETURN); init.visitMaxs(0,0); init.visitEnd();
        for(String s:new String[]{"hasChest","getHeaderHeight"}){
            boolean yes=s.equals("hasChest");
            MethodVisitor m=w.visitMethod(ACC_PUBLIC,s,yes?"()Z":"()I",null,null);
            m.visitCode(); m.visitInsn(yes?ICONST_1:ICONST_0); m.visitInsn(IRETURN); m.visitMaxs(0,0); m.visitEnd();
        }
        w.visitEnd();
        Class<?> layout=load(read(GUI+"$ChestLayout")), gui=load(w.toByteArray());
        Object g=gui.getConstructor().newInstance();
        gui.getField("border").set(g,new GuiBorderWidget());
        gui.getField("slotElement").set(null,new GuiElementScalable(0,0,18,18,64,64));
        Method pos=gui.getMethod("ct$positionChestSlot",ChestSlot.class,int.class,int.class);
        Method hit=gui.getMethod("ct$intersectsChest",Rectangle.class);
        {
            Method create=gui.getMethod("ct$create",Panel.class,int.class);
            GuiElementScalable el=new GuiElementScalable(0,0,12,18,64,64);
            gui.getField("slider").set(g,new GuiSliderWidget(el,el,el,el,el,el));
            for(int total:new int[]{54,61,100,150,200,223,224,225,259,260,261,300,332,333,512,400}){
                boolean triple=total==400;
                int center=triple?427:366, height=triple?500:386;
                gui.getField("field_146295_m").set(g,height);
                gui.getField("craftingLeft").set(g,center-88);
                Panel p=Panel.plan(2*center,height,total,0);
                if(total==54) {check(p==null);continue;}
                int left=center-p.centerOffset();
                if(total==150) check(!p.scroll && p.capacity+p.rows*p.columns==150);
                gui.getField("ct$panel").set(g,p);
                gui.getField("chestSlotCount").set(g,total);
                gui.getField("chestLayout").set(g,create.invoke(g,p,0));
                gui.getMethod("ct$configureChestWidgets").invoke(g);
                check(gui.getField("chestLeft").getInt(g)==left);
                GuiSliderWidget slider=(GuiSliderWidget)gui.getField("slider").get(g);
                check(((GuiBorderWidget)gui.getField("border").get(g)).width==p.width+(p.scroll?slider.width:0));
                if(total==200)check(p.columns==6 && p.topCount==92 && p.capacity==146 && p.rightRows==9 && !p.scroll);
                if(total==223 || total==224)check(!p.scroll && p.topCount==92 && p.capacity==158 && p.rightRows==11);
                if(triple) check(p.columns==8 && p.topCount==162 && p.capacity==282 && !p.scroll);
                if(total==260) check(p.leftColumns==6 && p.rows==14 && left==152);
                if(total==300) check(p.topCount==108 && p.rows==12 && p.columns==8);
                if(!triple) check(p.scroll==(total>332));
                if(p.scroll) check(p.topCount==76 && p.capacity==188 && p.rightRows==18 && p.columns==7);
                int pages=Math.max(0,(total-p.capacity+p.columns-1)/p.columns-p.rightRows);
                if(p.scroll) {
                    check(slider.xPos==left+p.width-7 && slider.yPos==7 && slider.height==18*p.rightRows);
                    check(slider.setSliderValue(999)==pages);
                    check((boolean)hit.invoke(g,new Rectangle(slider.xPos+9,8,1,1)));
                }
                for(int page=0;page<=pages;page++){
                    int first=p.scroll?p.capacity+page*p.columns:0;
                    gui.getField("firstSlotId").set(g,first);
                    final java.util.Set<java.awt.Point> drawn=new java.util.HashSet<>();
                    GuiElementScalable tile=new GuiElementScalable(0,0,18,18,64,64){
                        public int draw(int x,int y){
                            check(drawn.add(new java.awt.Point(x,y)));
                            return 18;
                        }
                    };
                    p.draw(tile,left+7,7,first,Math.min(total,Math.max(first,p.capacity)+p.rightRows*p.columns));
                    ChestSlot slot=new ChestSlot();
                    for(int i=0;i<total;i++){
                        if(p.scroll && i>=p.capacity && (i<first || i>=first+p.rightRows*p.columns))continue;
                        slot.index=i;
                        pos.invoke(g,slot,left+7,7);
                        boolean top=i<p.topCount;
                        boolean right=i>=p.capacity;
                        int index=top?i:right?i-p.capacity-page*p.columns:i-p.topCount;
                        int cols=top?p.topColumns:right?p.columns:p.leftColumns;
                        int x=left+8+index%cols*18+(right?p.wing+198+(p.scroll?6:0):0);
                        int y=8+index/cols*18+(top||(right && p.scroll)?0:p.step);
                        check(drawn.remove(new java.awt.Point(x-1,y-1)));
                        check(slot.field_75223_e==x && slot.field_75221_f==y);
                        check((boolean)hit.invoke(g,new Rectangle(x,y,16,16)));
                        if(!top)check(x+16<center-88 || x>center+88);
                    }
                    check(drawn.isEmpty());
                    check(!(boolean)hit.invoke(g,new Rectangle(center,p.step+20,1,1)));
                }
            }
            System.out.println("Three zones, fixed top and left, scrolling, hit tests passed");
            return;
        }

    }
}
