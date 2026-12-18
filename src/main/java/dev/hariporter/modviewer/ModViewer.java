package dev.hariporter.modviewer;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforgespi.language.IModInfo;

@Mod(ModViewer.ID)
public final class ModViewer {
 public static final String ID="modviewer";
 private static final int LEVEL=2,MAX_NODES=4096,MAX_EDGES=16384,GRID=45;
 private static final Pattern ID_FORMAT=Pattern.compile("[a-z][a-z0-9_]{1,63}");
 public ModViewer(){NeoForge.EVENT_BUS.addListener(ModViewer::register);}
 private static boolean allowed(CommandSourceStack s){return s.hasPermission(LEVEL);}
 private static boolean allowed(Player p){return p instanceof ServerPlayer sp&&sp.hasPermissions(LEVEL);}
 private static void register(RegisterCommandsEvent e){
  e.getDispatcher().register(Commands.literal(ID).requires(ModViewer::allowed)
   .executes(ctx->open(ctx.getSource(),null))
   .then(Commands.argument("mod",StringArgumentType.word()).suggests((ctx,build)->{
    if(allowed(ctx.getSource())){
     String q=build.getRemainingLowerCase();int count=0;
     if(q.length()<=64) for(String id:Graph.snapshot().nodes.keySet()){
      if(id.startsWith(q)){build.suggest(id);if(++count>=128)break;}
     }
    }
    return build.buildFuture();
   }).executes(ctx->open(ctx.getSource(),StringArgumentType.getString(ctx,"mod"))))
   .then(Commands.literal("info").then(Commands.argument("id",StringArgumentType.word())
    .executes(ctx->text(ctx.getSource(),StringArgumentType.getString(ctx,"id"))))));
 }
 private static int open(CommandSourceStack s,String id)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
  if(!allowed(s))return 0;
  ServerPlayer player=s.getPlayerOrException();if(!allowed(player))return 0;
  Graph g=Graph.snapshot();
  if(id!=null&&!g.nodes.containsKey(id)){s.sendFailure(Component.literal("No matching loaded server mod."));return 0;}
  player.openMenu(new SimpleMenuProvider((sync,inv,p)->new View(sync,inv,g,id),Component.literal("Mod Viewer: Server declarations")));
  return 1;
 }
 private static int text(CommandSourceStack s,String id){
  if(!allowed(s)||!s.isPlayer()||!allowed(s.getPlayer()))return 0;
  Graph g=Graph.snapshot();Node a=g.nodes.get(id);
  if(a==null){s.sendFailure(Component.literal("No matching loaded server mod."));return 0;}
  s.sendSuccess(()->Component.literal(a.label()+" | outgoing: "+g.out(a.id()).size()+" | incoming: "+g.in(a.id()).size()),false);
  for(Edge e:g.out(a.id()).stream().limit(8).toList())
   s.sendSuccess(()->Component.literal("Declares: "+e.to()+" | "+e.kind()+" | "+e.state()),false);
  for(Edge e:g.in(a.id()).stream().limit(8).toList())
   s.sendSuccess(()->Component.literal("Declared by: "+e.from()+" | "+e.kind()+" | "+e.state()),false);
  if(g.out(a.id()).size()>8||g.in(a.id()).size()>8)
   s.sendSuccess(()->Component.literal("Display limited to 8 each; open the paginated viewer for more."),false);
  return 1;
 }
 private static String display(String s,int max,boolean range){
  if(s==null)return "-";var b=new StringBuilder();
  for(int i=0;i<s.length()&&b.length()<max;i++){
   char x=s.charAt(i);
   if((x>='a'&&x<='z')||(x>='A'&&x<='Z')||(x>='0'&&x<='9')||
      (range?" ._+-[],()":" ._+-[]():,&'!").indexOf(x)>=0)b.append(x);
  }
  String t=b.toString().strip();return t.isEmpty()?"-":t;
 }
 private record Node(String id,String name,String version){String label(){return id+" "+version;}}
 private record Edge(String from,String to,String kind,String side,String range,String state){}
 private record Graph(NavigableMap<String,Node> nodes,Map<String,List<Edge>> outward,Map<String,List<Edge>> inward,boolean capped){
  List<Edge> out(String id){return outward.getOrDefault(id,List.of());}
  List<Edge> in(String id){return inward.getOrDefault(id,List.of());}
  static Graph snapshot(){
   TreeMap<String,IModInfo> raw=new TreeMap<>();var sorted=new TreeMap<String,Node>();boolean capped=false;
   for(IModInfo mod:ModList.get().getMods()){
    String id=mod.getModId();
    if(id==null||!ID_FORMAT.matcher(id).matches())continue;
    if(raw.size()>=MAX_NODES){capped=true;break;}
    raw.putIfAbsent(id,mod);
    sorted.putIfAbsent(id,new Node(id,display(mod.getDisplayName(),65,false),display(mod.getVersion().toString(),50,true)));
   }
   Map<String,List<Edge>> out=new TreeMap<>(),in=new TreeMap<>();
   int edges=0;
   outer:for(var row:raw.entrySet())for(IModInfo.ModVersion dep:row.getValue().getDependencies()){
    String target=dep.getModId();
    if(target==null||!ID_FORMAT.matcher(target).matches())continue;
    if(edges++>=MAX_EDGES){capped=true;break outer;}
    String from=row.getKey(),kind=dep.getType().name();
    var joined=raw.get(target);var range=dep.getVersionRange();
    String state=joined==null?"not loaded":range==null||range.containsVersion(joined.getVersion())?"matches range":"outside range";
    Edge edge=new Edge(from,target,kind,dep.getSide().name(),display(range==null?"any":range.toString(),64,true),state);
    out.computeIfAbsent(from,k->new ArrayList<>()).add(edge);
    if(joined!=null)in.computeIfAbsent(target,k->new ArrayList<>()).add(edge);
   }
   out.replaceAll((k,v)->v.stream().sorted(Comparator.comparing(Edge::to).thenComparing(Edge::kind)).toList());
   in.replaceAll((k,v)->v.stream().sorted(Comparator.comparing(Edge::from).thenComparing(Edge::kind)).toList());
   return new Graph(Collections.unmodifiableNavigableMap(sorted),Map.copyOf(out),Map.copyOf(in),capped);
  }
 }
 private enum Mode {ALL,DETAIL,OUT,IN}
 private static ItemStack icon(Item material,String title,List<String> lines){
  ItemStack stack=new ItemStack(material);
  stack.set(DataComponents.CUSTOM_NAME,Component.literal(title).withStyle(ChatFormatting.AQUA));
  if(!lines.isEmpty()){
   List<Component> lore=lines.stream().<Component>map(t->Component.literal(t).withStyle(ChatFormatting.GRAY)).toList();
   stack.set(DataComponents.LORE,new ItemLore(lore));
  }
  return stack;
 }
 private static ItemStack control(Item item,String text){return icon(item,text,List.of());}
 private static final class View extends ChestMenu {
  final UUID owner;final Graph graph;final SimpleContainer slots;
  final Map<Integer,Runnable> actions=new HashMap<>();
  String selected;Mode mode;int page;
  View(int sync,Inventory inv,Graph g,String id){this(sync,inv,g,id,new SimpleContainer(54));}
  private View(int sync,Inventory inv,Graph g,String id,SimpleContainer source){
   super(MenuType.GENERIC_9x6,sync,inv,source,6);
   owner=inv.player.getUUID();slots=source;graph=g;selected=id;mode=id==null?Mode.ALL:Mode.DETAIL;render();
  }
  private boolean canView(Player p){return p.getUUID().equals(owner)&&allowed(p);}
  @Override public boolean stillValid(Player p){return canView(p);}
  @Override public ItemStack quickMoveStack(Player p,int slot){return ItemStack.EMPTY;}
  @Override public void clicked(int slot,int button,ClickType kind,Player p){
   if(!canView(p)||p.containerMenu!=this||!getCarried().isEmpty()||slot<0||slot>=54||kind!=ClickType.PICKUP||button!=0)return;
   Runnable action=actions.get(slot);
   if(action!=null){action.run();render();}
  }
  private void route(Mode next){mode=next;page=0;}
  private void node(String id){selected=id;route(Mode.DETAIL);}
  private void show(int slot,ItemStack stack,Runnable action){slots.setItem(slot,stack);if(action!=null)actions.put(slot,action);}
  private <T> void paginate(List<T> entries,java.util.function.BiConsumer<Integer,T> display){
   int pages=Math.max(1,(entries.size()+GRID-1)/GRID);page=Math.clamp(page,0,pages-1);
   int start=page*GRID;
   for(int i=start;i<Math.min(start+GRID,entries.size());i++)display.accept(i-start,entries.get(i));
   if(page>0)show(45,control(Items.ARROW,"Previous page"),()->page--);
   if(page+1<pages)show(53,control(Items.ARROW,"Next page"),()->page++);
   show(49,icon(Items.PAPER,"Page "+(page+1)+" / "+pages,List.of(entries.size()+" visible rows",graph.capped()?"Snapshot limit applied":"Declared server-side data")),null);
  }
  private void render(){
   actions.clear();slots.clearContent();
   switch(mode){
    case ALL->paginate(new ArrayList<>(graph.nodes().values()),(i,n)->show(i,icon(Items.BOOK,n.label(),List.of(n.name(),"Select to view declared relationships")),()->node(n.id())));
    case DETAIL->{
     var n=graph.nodes().get(selected);
     show(13,icon(Items.BOOK,n.label(),List.of(n.name(),"Installed server mod; declared metadata only")),null);
     show(21,icon(Items.COMPASS,"Outgoing declarations",List.of(graph.out(selected).size()+" declaration(s)")),()->route(Mode.OUT));
     show(23,icon(Items.SPYGLASS,"Incoming dependents",List.of(graph.in(selected).size()+" installed dependent(s)")),()->route(Mode.IN));
    }
    case OUT,IN->{
     boolean incoming=mode==Mode.IN;var arcs=incoming?graph.in(selected):graph.out(selected);
     paginate(arcs,(i,e)->{
      String dst=incoming?e.from():e.to();
      show(i,icon(incoming?Items.SPYGLASS:Items.COMPASS,dst,List.of(e.kind()+" | "+e.side(),"Range "+e.range(),"Status: "+e.state(),
       incoming?"Declared by "+dst:"Declared from "+e.from())),graph.nodes().containsKey(dst)?()->node(dst):null);
     });
    }
   }
   if(mode!=Mode.ALL)show(47,control(Items.BOOK,"All installed mods"),()->route(Mode.ALL));
   if(mode==Mode.IN||mode==Mode.OUT)show(51,control(Items.BOOK,"Back to "+selected),()->route(Mode.DETAIL));
  }
 }
}