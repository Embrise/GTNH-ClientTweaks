import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.station.*;
import java.awt.Rectangle;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import java.lang.reflect.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import tconstruct.tools.gui.*;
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
    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "--preview-only".equals(args[0])) {
            new VerifyStation().test(false);
            return;
        }
        verifyButtons();
        new VerifyStation().test(false);
        new VerifyStation().test(true);
    }
    static void verifyButtons() throws Exception {
        // 2.5x diamond chest: absolute right edge 605, slider starts at 611.
        StorageButtons tab=new StorageButtons(138,30,605,0,0,296,127,768);
        check(tab.enabled && tab.x==309 && tab.y==-97);
        check(tab.intersects(new Rectangle(585,20,20,10)));
        check(!tab.intersects(new Rectangle(611,16,12,320)));
        check(!tab.intersects(new Rectangle(138,37,467,18)));
        Gui.atlas=new int[37][611];
        tab.draw(new GuiBorderWidget());
        for(int y=16;y<33;y++) for(int x=581;x<609;x++) check(Gui.atlas[y][x]!=0);
        Gui.atlas=null;
        StorageButtons named=new StorageButtons(10,4,110,10,40,128,80,320);
        check(named.enabled && named.x==-18 && named.y==-60);
        check(!named.intersects(new Rectangle(0,0,320,240)));
        check(!new StorageButtons(10,4,110,10,81,128,80,320).enabled);
        check(!new StorageButtons(10,13,110,0,0,128,80,320).enabled);
        check(new StorageButtons(10,14,110,0,0,128,80,320).enabled);
        StorageButtons side=StorageButtons.side(630,37,296,127,768,432);
        check(side.vertical && side.x==338 && side.y==-70);
        check(side.intersects(new Rectangle(633,56,1,1)));
        check(!side.intersects(new Rectangle(611,37,12,320)));
        check(StorageButtons.side(765,37,296,127,768,432)==null);
        check(StorageButtons.side(296,127,296,127,768,432)==null);
        check(StorageButtons.side(630,413,296,127,768,432)==null);
        check(Panel.plan(459,480,200,0)==null);
        check(Panel.plan(854,480,60,0)==null);
        for(int[] size:new int[][]{{460,320},{552,320},{600,410},{480,300},{640,338},
                {732,386},{854,451},{854,480},{854,500},{1280,676},{2560,1351},{512,320},{960,540},{549,309},{512,271},{480,270},{480,269},{640,360}})
            for(int header:new int[]{0,10,12})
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
                    && ((MethodInsnNode)n).owner.equals("gtnhclienttweaks/station/StorageButtons")
                    && ((MethodInsnNode)n).name.equals("current")) {
                check(m.desc.contains("IButtonPos;"));
                changes++;
            }
        }
        check(changes==1);
    }
    void test(boolean renumber) throws Exception {
        Layout.verticalSort=false;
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
        String host=org.objectweb.asm.Type.getInternalName(StorageButtons.Host.class);
        check(c.interfaces.contains(host));
        String screen=org.objectweb.asm.Type.getInternalName(GuiScreen.class);
        w.visit(V1_8,ACC_PUBLIC,c.name,null,screen,new String[]{host});
        for(FieldNode f:c.fields) if(f.name.matches("logic|MIN_BOOKMARK_COLUMNS|chestLayout|chestLeft|chestTop|border|slotElement|firstSlotId|slider|ct[$].*|craftingLeft|craftingTop|chestSlotCount"))
            w.visitField(ACC_PUBLIC|(f.access&ACC_STATIC),f.name,f.desc,null,null).visitEnd();
        w.visitField(ACC_PUBLIC,"header","I",null,null).visitEnd();
        for(MethodNode m:c.methods) if(m.name.matches("(ct[$])?(positionChestSlot|intersectsChest|configureChestWidgets)|selectChestLayout|ct[$]selectChestLayout|createRectangularLayout|createLShapedLayout|selectBetterCompleteLayout|selectBetterScrollingLayout|ct[$]create|ct[$]storageButtons|score|ceilDiv|fitsVertically")){
            m.access=ACC_PUBLIC|(m.access&ACC_STATIC);
            m.accept(w);
        }
        MethodVisitor init=w.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
        init.visitCode(); init.visitVarInsn(ALOAD,0);
        init.visitMethodInsn(INVOKESPECIAL,screen,"<init>","()V",false);
        init.visitInsn(RETURN); init.visitMaxs(0,0); init.visitEnd();
        for(String s:new String[]{"hasChest","getHeaderHeight"}){
            boolean yes=s.equals("hasChest");
            MethodVisitor m=w.visitMethod(ACC_PUBLIC,s,yes?"()Z":"()I",null,null);
            m.visitCode(); if(yes) m.visitInsn(ICONST_1);
            else { m.visitVarInsn(ALOAD,0); m.visitFieldInsn(GETFIELD,c.name,"header","I"); }
            m.visitInsn(IRETURN); m.visitMaxs(0,0); m.visitEnd();
        }
        w.visitEnd();
        Class<?> layout=load(read(GUI+"$ChestLayout")), gui=load(w.toByteArray());
        GuiScreen g=(GuiScreen)gui.getConstructor().newInstance();
        gui.getField("border").set(g,new GuiBorderWidget());
        gui.getField("slotElement").set(null,new GuiElementScalable(0,0,18,18,64,64));
        Method pos=gui.getMethod("ct$positionChestSlot",ChestSlot.class,int.class,int.class);
        Method hit=gui.getMethod("ct$intersectsChest",Rectangle.class);
        {
            Method create=gui.getMethod("ct$create",Panel.class,int.class);
            GuiElementScalable el=new GuiElementScalable(0,0,12,18,64,64);
            gui.getField("slider").set(g,new GuiSliderWidget(el,el,el,el,el,el));
            gui.getField("MIN_BOOKMARK_COLUMNS").set(null,4);
            gui.getField("logic").set(g,new tconstruct.tools.logic.CraftingStationLogic());
            Method select=gui.getMethod("ct$selectChestLayout");
            Field panel=gui.getField("ct$panel");
            gui.getField("header").set(g,12);
            if (!renumber) PreviewData.export(gui, layout, g, select, panel);
            gui.getField("field_146294_l").set(g,732);
            gui.getField("field_146295_m").set(g,412);
            gui.getField("craftingLeft").set(g,278);
            gui.getField("header").set(g,10);
            for (StorageLayout mode : new StorageLayout[]{StorageLayout.SYMMETRIC,StorageLayout.MIRROR,StorageLayout.ORIGINAL,StorageLayout.ADAPTIVE}) {
                Layout.current=mode;
                java.util.Properties settings=new java.util.Properties();
                settings.setProperty("storageLayout",mode.name());
                check(StorageLayout.read(settings)==mode);
                for (int count : new int[]{27,72,81,108,200,512}) {
                    gui.getField("chestSlotCount").set(g,count);
                    Object selected=select.invoke(g);
                    gui.getField("chestLayout").set(g,selected);
                    int shift=gui.getField("ct$mirror").getInt(g);
                    check((shift>=0)==(mode==StorageLayout.MIRROR));
                    if (mode==StorageLayout.SYMMETRIC) check((panel.get(g)!=null)==(count>60));
                    if (mode==StorageLayout.ORIGINAL) check(panel.get(g)==null);
                    if (mode!=StorageLayout.MIRROR) continue;
                    gui.getMethod("ct$configureChestWidgets").invoke(g);
                    int left=gui.getField("chestLeft").getInt(g);
                    check(left+shift==454);
                    Field fixed=layout.getDeclaredField("topCapacity"), visible=layout.getDeclaredField("visibleCapacity");
                    fixed.setAccessible(true);
                    visible.setAccessible(true);
                    int prefix=fixed.getInt(selected);
                    if (count==108) check(prefix>0 && shift>0);
                    if (count==512) check(((GuiSliderWidget)gui.getField("slider").get(g)).xPos>454);
                    gui.getField("firstSlotId").set(g,count==512?prefix:0);
                    ChestSlot slot=new ChestSlot();
                    for(int i=0;i<Math.min(count,visible.getInt(selected));i++) {
                        slot.index=i;
                        pos.invoke(g,slot,left+7,17);
                        if (i>=prefix) check(slot.field_75223_e>=462);
                        check((boolean)hit.invoke(g,new Rectangle(slot.field_75223_e,slot.field_75221_f,16,16)));
                    }
                    gui.getField("header").set(g,0);
                    gui.getField("chestTop").set(g,36);
                    StorageButtons mirrored=((StorageButtons.Host)g).ct$storageButtons();
                    check(mirrored.enabled && mirrored.x>=176+20 && mirrored.y==36);
                    check((boolean)hit.invoke(g,new Rectangle(278+mirrored.x-20,26,20,10)));
                    gui.getField("header").set(g,10);
                    gui.getField("chestTop").set(g,0);
                }
            }
            gui.getField("firstSlotId").set(g,0);
            System.out.println("Layout switching, mirror slots and button handling passed");
            // Run the real TConstruct selector, alternating large and small chests
            // on the same GUI to catch stale panels after a resize or chest change.
            for(int title:new int[]{0,10,12})
            for(int[] sample:new int[][]{
                    {732,412,72,0},{732,458,72,0},{732,386,200,1},{732,386,81,0},{732,458,81,0},{732,386,108,0},{732,386,150,title==0?0:1},
                    {854,500,150,0},{854,500,400,1},{854,500,81,0},
                    {640,360,200,1},{640,360,81,0},{1280,720,200,0},
                    {732,386,512,1},{732,386,54,0},{450,300,400,0}}) {
                gui.getField("header").set(g,title);
                gui.getField("field_146294_l").set(g,sample[0]);
                gui.getField("field_146295_m").set(g,sample[1]);
                gui.getField("chestSlotCount").set(g,sample[2]);
                Object selected=select.invoke(g);
                check((panel.get(g)!=null)==(sample[3]==1));
                if(sample[2]==81 || sample[2]==72) {
                    int top=sample[2]==72?14:13, side=sample[2]==72?4:5, fixed=2*top;
                    gui.getField("chestLayout").set(g,selected);
                    ChestSlot slot=new ChestSlot();
                    for(int i=0;i<sample[2];i++){
                        slot.index=i;
                        pos.invoke(g,slot,7,7);
                        check(slot.field_75223_e==8+18*(i<fixed?i%top:(i-fixed)%side));
                        check(slot.field_75221_f==8+18*(i<fixed?i/top:2+(i-fixed)/side));
                    }
                    for(String name:new String[]{"topColumns","topCapacity","columns","visibleRows","visibleCapacity"}) {
                        Field f=layout.getDeclaredField(name);
                        f.setAccessible(true);
                        check(f.getInt(selected)==(name.equals("topColumns")?top:name.equals("topCapacity")?fixed:
                                name.equals("columns")?side:name.equals("visibleRows")?11:sample[2]));
                    }
                } else if(panel.get(g)==null) {
                    Object original=gui.getMethod("selectChestLayout").invoke(g);
                    for(Field f:layout.getDeclaredFields()) {
                        f.setAccessible(true);
                        check(f.get(original).equals(f.get(selected)));
                    }
                }
            }
            gui.getField("field_146294_l").set(g,732);
            gui.getField("field_146295_m").set(g,386);
            gui.getField("MIN_BOOKMARK_COLUMNS").set(null,9);
            select.invoke(g);
            check(panel.get(g)==null);
            gui.getField("MIN_BOOKMARK_COLUMNS").set(null,4);
            gui.getField("header").set(g,0);
            for(boolean adaptive:new boolean[]{false,true})
            for(int total:adaptive ? new int[]{140,200,243,400} : new int[]{54,61,100,150,200,223,224,225,259,260,261,300,332,333,512,400}){
                boolean triple=!adaptive && total==400;
                int center=triple?427:366, height=triple?500:386;
                if (adaptive && total==140) {center=274; height=309;}
                if (adaptive && total==400) {center=384; height=432;}
                gui.getField("field_146295_m").set(g,height);
                gui.getField("craftingLeft").set(g,center-88);
                Panel p=Panel.plan(2*center,height,total,0);
                if (adaptive) {
                    Layout.current=StorageLayout.ADAPTIVE;
                    gui.getField("field_146294_l").set(g,2*center+(total==140?1:0));
                    gui.getField("chestSlotCount").set(g,total);
                    select.invoke(g);
                    p=(Panel)panel.get(g);
                    check(p!=null && p.scroll==(total==400));
                    if(total==140) check(p.topColumns==15 && p.capacity==80 && p.rightStart==0);
                    if(total==243) check(p.topColumns==25 && p.topCount==75 && p.capacity==159 && p.rightStart==3);
                    if(total==400) check(p.topColumns==18 && p.capacity==210 && p.rightRows==20 && p.columns==7);
                    if(total==200 || total==400) check((center-p.centerOffset()-9)/18==7);
                }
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
                GuiBorderWidget frame=(GuiBorderWidget)gui.getField("border").get(g);
                gui.getField("chestTop").set(g,30);
                gui.getField("ct$buttons").set(g,null);
                Minecraft mc=Minecraft.func_71410_x();
                mc.field_71462_r=g;
                Layout.current=StorageLayout.ORIGINAL;
                check(StorageButtons.current()==null);
                Layout.current=adaptive?StorageLayout.ADAPTIVE:StorageLayout.SYMMETRIC;
                StorageButtons placed=StorageButtons.current();
                mc.field_71462_r=null;
                int buttonRight=left+frame.width-7-(p.scroll?slider.width+6:0);
                check(placed.enabled && placed.x+center-88==buttonRight && placed.y==30);
                check((boolean)hit.invoke(g,new Rectangle(buttonRight-20,20,20,10)));
                Layout.verticalSort=true;
                gui.getField("ct$buttons").set(g,null);
                StorageButtons vertical=((StorageButtons.Host)g).ct$storageButtons();
                check(vertical.vertical && vertical.y==57);
                check(vertical.x+center-88==left+frame.width+4);
                if (p.scroll) check(!vertical.intersects(new Rectangle(slider.xPos,37,slider.width,20)));
                // A narrow right margin must fall back without changing the saved preference.
                int windowWidth=g.field_146294_l;
                g.field_146294_l=left+frame.width+3;
                gui.getField("ct$buttons").set(g,null);
                StorageButtons fallback=((StorageButtons.Host)g).ct$storageButtons();
                check(fallback.enabled && !fallback.vertical && Layout.verticalSort);
                check(fallback.x==placed.x && fallback.y==placed.y);
                g.field_146294_l=windowWidth;
                Layout.verticalSort=false;
                gui.getField("chestTop").set(g,0);
                gui.getField("ct$buttons").set(g,null);
                gui.getField("ct$requested").set(g,false);
                int sideTop=14+p.step, bottom=sideTop+(!adaptive && p.rows==9?166:p.rows*18);
                int half=adaptive && p.middle==11 ? 92 : 88;
                int a=center-half, b=center+half;
                int thickness=adaptive ? 7 : 11;
                Gui.atlas=new int[bottom][left+frame.width];
                p.border(frame,0);
                for(int i=0;i<7;i++) {
                    check((Gui.atlas[i][center]-1)/64==i);
                    check((Gui.atlas[bottom-7+i][left+10]-1)/64==57+i);
                    check((Gui.atlas[sideTop][a-7+i]-1)%64==57+i);
                    check((Gui.atlas[sideTop][b+i]-1)%64==i);
                }
                for(int j=sideTop;j<bottom;j++){
                    for(int i=0;i<thickness;i++)check(Gui.atlas[j][a-1-i]>0 && Gui.atlas[j][b+i]>0);
                    check(Gui.atlas[j][a]==0 && Gui.atlas[j][b-1]==0);
                }
                // Only symmetric mode adds four logical pixels on both
                // sides. Sample away from the elbow and bottom border so the
                // horizontal frame cannot hide a duplicated divider fill.
                int gapRow=sideTop+10;
                if (gapRow<bottom-7)
                    check(Gui.atlas[gapRow][a-thickness-1]==0 && Gui.atlas[gapRow][b+thickness]==0);
                Gui.atlas=null;
                for(int edge:new int[]{a-1,b}) {
                    check((boolean)hit.invoke(g,new Rectangle(edge,bottom-1,1,1)));
                    check(!(boolean)hit.invoke(g,new Rectangle(edge,bottom,1,1)));
                }
                if(total==200)check(p.columns==6 && p.topCount==92 && p.capacity==146 && p.rightRows==9 && !p.scroll);
                if(total==223 || total==224)check(!p.scroll && p.topCount==92 && p.capacity==158 && p.rightRows==11);
                if(triple) check(p.columns==8 && p.topCount==162 && p.capacity==282 && !p.scroll);
                if(total==260) check(p.leftColumns==6 && p.rows==14 && left==152);
                if(total==300) check(p.topCount==108 && p.rows==12 && p.columns==8);
                if(!adaptive && !triple) check(p.scroll==(total>332));
                if(!adaptive && p.scroll) check(p.topCount==76 && p.capacity==188 && p.rightRows==18 && p.columns==7);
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
                        int x=left+8+index%cols*18+(right?p.wing+(p.middle==10?190:198)+(p.scroll&&!adaptive?6:0):0);
                        int y=8+index/cols*18+(top||(right && (p.scroll || p.middle==10))?0:p.step);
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
