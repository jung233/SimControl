package io.github.wificalling.simcontrol;
import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public final class MainActivity extends Activity {
 int tab=0,slot=1,filter=0,bg,cardColor,ink,muted,accent,soft,line;
 Bundle state=new Bundle(); LinearLayout root,body,footer;ScrollView scroll;TextView subtitle,notice;
 final TextView[] live=new TextView[2],simTitles=new TextView[2];final java.util.HashSet<String> expanded=new java.util.HashSet<>();final ArrayList<Button> controls=new ArrayList<>();
 final Handler handler=new Handler(Looper.getMainLooper());Coordinator coordinator;Dialog activeDialog;boolean working;String message="";String lastRender="";
 interface Job{void run()throws Exception;}
 String lastControls="";
 String controlsKey(){
  StringBuilder key=new StringBuilder();
  for(int s=0;s<2;s++){
   String k=Contract.k(s,"");
   for(String field:new String[]{"subId","identity","simCountry","intent","wfcUser","wfcAvailable"})
    key.append(state.get(k+field)).append('|');
  }
  return key.toString();
 }
 final Runnable ticker=new Runnable(){public void run(){
  try{
   state=Contract.call(MainActivity.this,"snapshot",null);updateLive();
   if(activeDialog==null&&!working&&(tab==2?!statusKey().equals(lastRender):Contract.VENUS&&!controlsKey().equals(lastControls))){
    int y=scroll.getScrollY();render();scroll.post(()->scroll.scrollTo(0,y));
   }
  }catch(Exception ignored){}
  handler.postDelayed(this,2000);
 }};
 @Override public void onCreate(Bundle saved){super.onCreate(saved);if(saved!=null){tab=saved.getInt("tab");slot=saved.getInt("slot",1);filter=saved.getInt("filter");}else slot=getPreferences(0).getInt("slot",Contract.VENUS?0:1);colors();coordinator=new Coordinator(this,t->runOnUiThread(()->{message=t;updateMessage();}));render();if(!Contract.VENUS&&!state.getBoolean("migrated"))job(()->Migration.run(this),null);}
 @Override protected void onResume(){super.onResume();handler.post(ticker);}
 @Override protected void onPause(){handler.removeCallbacks(ticker);super.onPause();}
 @Override protected void onSaveInstanceState(Bundle b){b.putInt("tab",tab);b.putInt("slot",slot);b.putInt("filter",filter);super.onSaveInstanceState(b);}
 @Override public void onBackPressed(){if(tab!=0){tab=0;render();}else super.onBackPressed();}
 void colors(){boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;bg=dark?0xff162320:0xfff3f5f5;cardColor=dark?0xff20312c:0xffffffff;ink=dark?0xffe1eae5:0xff1c2c2b;muted=dark?0xffa0b4aa:0xff71817f;accent=dark?0xff83cbb3:0xff176b61;soft=dark?0xff2e473d:0xffe8f3ef;line=dark?0xff30443c:0xffe8edec;getWindow().setStatusBarColor(bg);getWindow().setNavigationBarColor(cardColor);getWindow().getDecorView().setSystemUiVisibility(dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);}
 int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
 GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
 LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(1);return v;}
 LinearLayout row(){LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
 TextView text(LinearLayout parent,String value,int size,int color){TextView t=new TextView(this);t.setText(value);t.setTextColor(color);t.setTextSize(size);t.setPadding(0,dp(5),0,dp(5));parent.addView(t);return t;}
 TextView title(LinearLayout p,String s){TextView t=text(p,s,17,ink);t.setTypeface(null,Typeface.BOLD);return t;}
 LinearLayout card(LinearLayout parent){LinearLayout v=column();v.setPadding(dp(18),dp(12),dp(18),dp(12));v.setBackground(shape(cardColor,17));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,dp(8),0,dp(8));parent.addView(v,lp);return v;}
 Button button(LinearLayout parent,String label,boolean primary,Runnable click){Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTextSize(14);b.setTextColor(primary?bg:accent);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setPadding(dp(12),dp(6),dp(12),dp(6));b.setBackground(shape(primary?accent:soft,12));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,dp(5),0,dp(5));parent.addView(b,lp);b.setEnabled(!working);b.setOnClickListener(v->{if(!working)click.run();});controls.add(b);return b;}
 void action(LinearLayout parent,String name,String detail,Runnable click){LinearLayout v=column();v.setPadding(0,dp(9),0,dp(9));text(v,name+"  ›",16,ink);if(!detail.isEmpty())text(v,detail,12,muted);parent.addView(v);v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(soft),null,null));v.setOnClickListener(w->{if(!working)click.run();});}
 TextView kv(LinearLayout parent,String label,String value){LinearLayout r=row();TextView l=new TextView(this);l.setText(label);l.setTextSize(12);l.setTextColor(muted);l.setPadding(0,dp(5),dp(12),dp(5));r.addView(l,new LinearLayout.LayoutParams(dp(84),-2));TextView t=new TextView(this);t.setText(value);t.setTextSize(13);t.setTextColor(ink);t.setPadding(0,dp(5),0,dp(5));r.addView(t,new LinearLayout.LayoutParams(0,-2,1));parent.addView(r);return t;}
 void expandable(LinearLayout parent,String label,String value){expandable(parent,label,value,label+value);}
 void expandable(LinearLayout parent,String label,String value,String key){LinearLayout group=column();TextView content=text(group,value,12,muted);content.setTextIsSelectable(true);group.setVisibility(expanded.contains(key)?View.VISIBLE:View.GONE);Button b=button(parent,label+"  ﹀",false,()->{boolean open=group.getVisibility()!=View.VISIBLE;group.setVisibility(open?View.VISIBLE:View.GONE);if(open)expanded.add(key);else expanded.remove(key);});b.setTextSize(12);parent.addView(group);}
 void segment(LinearLayout parent,String[] labels,int selected,java.util.function.IntConsumer choose){LinearLayout r=row();r.setPadding(dp(3),dp(3),dp(3),dp(3));r.setBackground(shape(soft,12));for(int i=0;i<labels.length;i++){final int n=i;Button b=new Button(this);b.setText(labels[i]);b.setAllCaps(false);b.setTextSize(13);b.setTextColor(selected==i?ink:muted);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setPadding(dp(3),0,dp(3),0);b.setBackground(shape(selected==i?cardColor:soft,10));r.addView(b,new LinearLayout.LayoutParams(0,-2,1));b.setOnClickListener(v->{if(!working){for(int j=0;j<r.getChildCount();j++){Button item=(Button)r.getChildAt(j);item.setBackground(shape(j==n?cardColor:soft,10));item.setTextColor(j==n?ink:muted);}choose.accept(n);}});}parent.addView(r);}
 Bundle ui(){Bundle result=new Bundle(state);for(String key:new ArrayList<>(result.keySet()))if(key.startsWith("draft."))ConfigProvider.put(result,key.substring(6),result.get(key));return result;}
 Bundle profile(int s){Bundle result=ui();String k=Contract.k(s,"");for(String field:new String[]{"fixCountry","country","overwrite","master","home","roaming"})if(result.containsKey(k+"saved."+field))ConfigProvider.put(result,k+field,result.get(k+"saved."+field));return result;}
 void draft(int s,String key,Object value){Bundle q=new Bundle();ConfigProvider.put(q,Contract.k(s,key),value);state=Contract.call(this,"editDraft",q);}
 void saveProfile(int s,Bundle q,String identity){q.putInt("slot",s);q.putString("identity",identity);state=Contract.call(this,"saveProfile",q);message="方案已保存，下次开启时使用";dismiss();render();}
 void setSlot(int n){slot=n;getPreferences(0).edit().putInt("slot",n).apply();render();}
 void render(){
  Arrays.fill(live,null);Arrays.fill(simTitles,null);state=Contract.call(this,"snapshot",null);controls.clear();root=column();root.setBackgroundColor(bg);setContentView(root);
  LinearLayout head=row();head.setPadding(dp(22),dp(18),dp(18),dp(10));LinearLayout labels=column();title(labels,tab==0?"双卡控制":tab==1?"Wi-Fi 通话":"当前状态").setTextSize(25);subtitle=text(labels,tab==0?(state.getBoolean("override")?"普通飞行模式":state.getBoolean("enabled")?"自定义双卡方案":"等待应用方案"):tab==1?"国家码、IMS 与保护策略":"解析结果与已应用设置比对",12,muted);head.addView(labels,new LinearLayout.LayoutParams(0,-2,1));Button query=new Button(this);query.setText(tab==2?"刷新":"查询");query.setTextColor(accent);query.setBackground(shape(soft,12));query.setOnClickListener(v->query());query.setEnabled(!working);head.addView(query,new LinearLayout.LayoutParams(dp(70),dp(48)));root.addView(head);
  notice=new TextView(this);notice.setTextSize(12);notice.setTextColor(accent);notice.setPadding(dp(22),dp(7),dp(22),dp(7));root.addView(notice);updateMessage();
  scroll=new ScrollView(this);scroll.setFillViewport(true);body=column();body.setPadding(dp(18),0,dp(18),dp(16));scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));footer=column();footer.setPadding(dp(18),0,dp(18),dp(8));
  if(tab==0)home();else if(tab==1)wfc();else status();root.addView(footer);lastControls=controlsKey();
  LinearLayout nav=row();nav.setPadding(dp(10),dp(5),dp(10),dp(9));nav.setBackgroundColor(cardColor);String[] names={"首页","VoWiFi","状态"};for(int i=0;i<3;i++){final int index=i;Button b=new Button(this);b.setText(names[i]);b.setAllCaps(false);b.setTextColor(tab==i?accent:muted);b.setTextSize(13);b.setPadding(dp(4),0,dp(4),0);b.setBackground(shape(tab==i?soft:cardColor,12));nav.addView(b,new LinearLayout.LayoutParams(0,dp(52),1));b.setOnClickListener(v->{tab=index;render();});}root.addView(nav);lastRender=statusKey();
 }
 void home(){Bundle draft=ui();text(body,state.getBoolean("wifi")?"Wi-Fi · "+state.getString("ssid","已连接"):"Wi-Fi 未连接",13,muted);
  if(state.getBoolean("hasDraft"))text(body,"有未应用的更改",13,accent);
  if(Contract.VENUS){
   text(body,"开启 Wi-Fi 通话会关闭同卡蜂窝搜索。所有在用卡都关闭蜂窝时，自动进入飞行模式并保留 Wi-Fi。",13,muted);
   action(body,"系统开关与漫游偏好","查看本地、漫游通话模式及短信服务",this::quickSettings);
  }
  for(int s=0;s<2;s++){final int selected=s;String k=Contract.k(s,"");LinearLayout c=card(body);simTitles[s]=title(c,"卡 "+(s+1)+" · "+state.getString(k+"simName","等待电话服务"));live[s]=text(c,homeState(s),13,accent);
  if(Contract.VENUS&&StatusViewModel.live(state)&&state.getInt(k+"subId",-1)<0)continue;
   if(Contract.VENUS&&draft.getBoolean(k+"wfc")&&!state.getBoolean(k+"intent"))
    action(c,Contract.bound(state,s)?"重新开启 Wi-Fi 通话":"确认当前 SIM 并开启",StatusViewModel.country(state.getString(k+"simCountry","")),()->begin(selected));
   switchRow(c,"蜂窝搜索",draft.getBoolean(k+"cell",s==0),on->{draft(selected,"cell",on);render();});switchRow(c,"Wi-Fi 通话",draft.getBoolean(k+"wfc",s==1),on->{draft(selected,"wfc",on);render();});
   action(c,"VoWiFi 设置",StatusViewModel.countryPlan(profile(s),s),()->{tab=1;setSlot(selected);});AttributionSheets.homeRow(this,c,selected);}
  if(state.getBoolean("hasDraft")||state.getBoolean("override")||!state.getBoolean("enabled")){button(footer,state.getBoolean("override")?"恢复已保存方案":"应用更改",true,()->begin(-1));if(state.getBoolean("hasDraft"))button(footer,"撤销更改",false,()->{state=Contract.call(this,"discardDraft",null);render();});}
 }
 String homeState(int s){String k=Contract.k(s,"");if(!StatusViewModel.live(state))return "等待电话服务";String cell=state.getInt(k+"radio",-1)==0?"蜂窝已关闭":state.getString(k+"networkType","蜂窝开启");if(!state.getString(k+"roamingState","").isEmpty()&&state.getString(k+"roamingState","").contains("漫游")&&!state.getString(k+"roamingState").equals("未漫游"))cell+=" · "+state.getString(k+"roamingState");return cell+" · "+StatusViewModel.wfcState(state,s);}
 void wfc(){segment(body,new String[]{"卡 1","卡 2"},slot,this::setSlot);String k=Contract.k(slot,"");Bundle p=profile(slot);LinearLayout c=card(body);title(c,state.getString(k+"simName","等待电话服务"));live[slot]=text(c,StatusViewModel.wfcState(state,slot),16,accent);text(c,"系统开关："+StatusViewModel.yes(state,k+"wfcUser"),12,muted);
  LinearLayout settings=card(body);action(settings,"国家码",StatusViewModel.countryPlan(p,slot),()->SettingsSheets.country(this,slot));action(settings,"IMS 能力",StatusViewModel.imsPlan(p,slot),()->SettingsSheets.ims(this,slot));action(settings,"保护模式",StatusViewModel.protection(ui(),slot),()->SettingsSheets.protection(this,slot));if(ui().getInt(k+"protection",2)!=0)action(settings,"自动恢复",StatusViewModel.recovery(ui(),slot),()->SettingsSheets.recovery(this,slot));
  if(Contract.VENUS&&slot==0){
   LinearLayout sim=card(body);title(sim,"卡 1 · 单卡触发");
   venusProgress=text(sim,venusSummary(),13,muted);
   switchRow(sim,"重启或换卡后跟随当前 SIM 唤起",state.getBoolean("venusFollow"),
      on->recoveryOption(on,state.getBoolean("venusRepair")));
   switchRow(sim,"自动修复基带漫游通话",state.getBoolean("venusRepair"),
      on->recoveryOption(state.getBoolean("venusFollow"),on));
   action(sim,"跟随 SIM 并重试","飞行模式下重启 Wi-Fi",()->venusAction("syncVenusSim","备份并同步卡 1 持久地区，关闭本卡蜂窝，短暂断开 Wi-Fi 后重新注册。"));
   action(sim,"使用当前地区重试","保留持久地区",()->venusAction("retryWifiOnly","关闭本卡蜂窝，短暂断开 Wi-Fi 后重新注册。"));
   action(sim,"跟随 SIM 并补全 DNS","适用于热点缺少 DNS",()->venusAction("syncVenusSimDns",SINGLE_SIM_NOTICE));
   action(sim,"恢复地区","从本机原始备份恢复",()->venusAction("restoreVenus","恢复卡 1 首次备份中的持久地区。"));
  }
  if(state.getBoolean("hasDraft"))text(body,"有未应用的网络或保护配置",12,accent);
  if(state.getInt(k+"subId",-1)<0)text(footer,"等待有效 SIM",13,muted);else if(state.getBoolean(k+"wfcUser")||state.getBoolean(k+"wfcAvailable")){button(footer,"关闭 VoWiFi",false,()->closeWfc(slot));button(footer,"应用方案并重新开启",true,()->begin(slot));}else button(footer,"开启 VoWiFi",true,()->begin(slot));
 }
 TextView venusProgress;
 void recoveryOption(boolean follow,boolean repair){
  Bundle request=new Bundle();request.putInt("subId",state.getInt("s0.subId",-1));
  request.putBoolean("follow",follow);request.putBoolean("repair",repair);
  Runnable save=()->{try{Contract.call(this,"venusRecovery",request);}catch(Exception e){toast(e.getMessage());}render();};
  boolean adding=follow&&!state.getBoolean("venusFollow")||repair&&!state.getBoolean("venusRepair");
  if(!adding){save.run();return;}
  String notice=(follow?"重启或更换卡 1 的 SIM 后，按当前 SIM 的归属地自动应用单卡方案。手动关闭 Wi-Fi 通话可停止本次恢复。\n":"")+
    (repair?"在单卡飞行模式且蜂窝脱网时，备份并修复基带漫游通话开关，按需热刷新卡 1。":"");
  new AlertDialog.Builder(this).setTitle("确认自动恢复").setMessage(notice)
    .setPositiveButton("确认",(d,w)->save.run()).setNegativeButton("取消",(d,w)->render())
    .setOnCancelListener(d->render()).show();
 }
 static final String SINGLE_SIM_NOTICE="卡 1 将关闭蜂窝搜索，开启漫游 Wi-Fi 通话并请求仅 Wi-Fi，备份并按当前 SIM 同步持久地区，再重连 Wi-Fi。热点缺少 DNS 时，本次连接使用 1.1.1.1 和 223.5.5.5。";
 String venusSummary(){return "SIM "+StatusViewModel.country(state.getString("s0.simCountry",""))+" · 持久地区 "+state.getString("s0.efsSnapshot","待查询")+" · IMS "+state.getString("s0.imsCountry","待查询")+"\n"+state.getString("s0.phase","等待操作");}
 void venusAction(String op,String message){
  if(!op.equals("restoreVenus")&&(!Contract.bound(state,0)||state.getBoolean("hasDraft"))){
   begin(0);return;
  }
  Bundle request=new Bundle();request.putString("identity",state.getString("s0.identity",""));
  new AlertDialog.Builder(this).setTitle("卡 1 · "+StatusViewModel.country(state.getString("s0.simCountry",""))).setMessage(message)
   .setNegativeButton("取消",null).setPositiveButton("执行",(d,w)->{
    try{Contract.call(this,op,request);toast("任务已启动");}
    catch(Exception e){toast(e.getMessage());}
   }).show();
 }
 void status(){segment(body,new String[]{"全部","卡 1","卡 2"},filter,n->{filter=n;render();});if(state.getBoolean("hasDraft"))text(body,"有未应用草稿；以下与已应用设置比对",12,accent);
  int differences=0,unknown=0;for(int s=0;s<2;s++)if(state.getInt(Contract.k(s,"subId"),-1)>=0)for(StatusViewModel.Item i:StatusViewModel.items(state,s)){if(i.result.equals("不一致"))differences++;if(i.result.equals("未读取"))unknown++;}
  text(body,!StatusViewModel.live(state)?"电话状态待更新":differences>0?differences+" 项不一致"+(unknown>0?" · "+unknown+" 项未读取":""):unknown>0?unknown+" 项尚未读取":"已完成的控制项与设置一致",14,accent);
  if(!state.containsKey("s0.networkTime"))text(body,"蜂窝详情等待新版电话 Hook；重启后可读取",12,muted);
  for(int s=0;s<2;s++)if(filter==0||filter==s+1){String k=Contract.k(s,"");title(body,"卡 "+(s+1)+" · "+state.getString(k+"simName","等待电话服务"));if(state.getInt(k+"subId",-1)<0){text(body,"未插卡或 SIM 尚未加载",13,muted);continue;}
   java.util.List<StatusViewModel.Item> items=StatusViewModel.items(state,s);networkStatus(items.get(0),items.get(1),s);
   for(int index=2;index<items.size();index++){StatusViewModel.Item i=items.get(index);LinearLayout c=card(body);statusHeading(c,i,16);kv(c,"设置目标",i.target);kv(c,!Contract.VENUS&&i.title.equals("IMS 能力")?"内存查询":"实际结果",i.actual);if(!i.carrier.isEmpty()){TextView services=kv(c,"运营商返回",i.carrier);services.setSingleLine(true);services.setAutoSizeTextTypeUniformWithConfiguration(10,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);services.setEllipsize(android.text.TextUtils.TruncateAt.END);}expandable(c,"查看详情",i.details,"status."+s+"."+i.title);}
   LinearLayout protection=card(body);title(protection,"保护与恢复");kv(protection,"保护",StatusViewModel.protection(state,s));kv(protection,"恢复",StatusViewModel.recovery(state,s));kv(protection,"当前",StatusViewModel.wfcState(state,s));if(state.getInt(k+"recovery")==2)kv(protection,"最近公网 IP",state.getString(k+"lastIp","未查询")+(state.getLong(k+"ipNetwork",-1)==state.getLong("networkId",-2)?" · 当前网络":" · 历史网络")+(state.getLong(k+"ipTime",0)>0?" · "+Math.max(0,(SystemClock.elapsedRealtime()-state.getLong(k+"ipTime"))/1000)+" 秒前":""));
  }
  expandable(body,"诊断详情",Coordinator.summary(state)+"\n\n"+diagnostics(),"diagnostics");button(body,"导出查询结果",false,this::export);
 }
 void statusHeading(LinearLayout parent,StatusViewModel.Item item,int size){LinearLayout head=row();TextView name=new TextView(this);name.setText(item.title);name.setTextSize(size);name.setTypeface(null,Typeface.BOLD);name.setTextColor(ink);head.addView(name,new LinearLayout.LayoutParams(0,-2,1));TextView badge=new TextView(this);badge.setText(item.result);badge.setTextSize(11);badge.setTextColor(item.result.equals("不一致")?0xffb66c25:accent);badge.setPadding(dp(6),dp(5),dp(6),dp(5));badge.setBackground(shape(soft,12));head.addView(badge);parent.addView(head);}
 void networkStatus(StatusViewModel.Item cellular,StatusViewModel.Item wifi,int s){LinearLayout c=card(body),columns=row();columns.setGravity(Gravity.TOP);StatusViewModel.Item[] items={cellular,wifi};for(int n=0;n<2;n++){LinearLayout col=column();statusHeading(col,items[n],14);text(col,"设置目标",11,muted);text(col,items[n].target,13,ink);text(col,"实际结果",11,muted);text(col,items[n].actual,13,ink);columns.addView(col,new LinearLayout.LayoutParams(0,-2,1));if(n==0){View divider=new View(this);divider.setBackgroundColor(line);LinearLayout.LayoutParams gap=new LinearLayout.LayoutParams(dp(1),dp(130));gap.setMargins(dp(12),0,dp(12),0);columns.addView(divider,gap);}}c.addView(columns);expandable(c,"查看详情",cellular.title+"\n"+cellular.details+"\n\n"+wifi.title+"\n"+wifi.details,"status."+s+".network");}
 String diagnostics(){StringBuilder t=new StringBuilder();for(int s=0;s<2;s++){String k=Contract.k(s,"");t.append("\n卡 ").append(s+1).append('\n').append(state.getString(k+"countrySnapshot","未读取")).append('\n').append(state.getString(k+"smsSnapshot","未读取")).append('\n');}return t.toString();}
 void export(){new AlertDialog.Builder(this).setTitle("导出查询结果").setItems(new String[]{"可读摘要","完整诊断"},(d,index)->{String t=StatusViewModel.readable(state);if(index==1)t+="\n"+Coordinator.summary(state)+"\n"+diagnostics();startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,t),"导出状态"));}).show();}
 void switchRow(LinearLayout parent,String label,boolean value,java.util.function.Consumer<Boolean> change){Switch sw=new Switch(this);sw.setText(label);sw.setTextSize(15);sw.setTextColor(ink);sw.setPadding(0,dp(12),0,dp(12));sw.setMinHeight(dp(52));sw.setChecked(value);parent.addView(sw,new LinearLayout.LayoutParams(-1,-2));sw.setOnCheckedChangeListener((v,on)->{if(!working)change.accept(on);});}
 void updateLive(){if(tab==0)for(int s=0;s<2;s++){if(live[s]!=null)live[s].setText(homeState(s));if(simTitles[s]!=null)simTitles[s].setText("卡 "+(s+1)+" · "+state.getString(Contract.k(s,"simName"),"等待电话服务"));}else if(tab==1&&live[slot]!=null){live[slot].setText(StatusViewModel.wfcState(state,slot));if(slot==0&&venusProgress!=null)venusProgress.setText(venusSummary());}}
 String statusKey(){StringBuilder k=new StringBuilder();for(String key:new TreeSet<>(state.keySet()))if(!key.endsWith("networkTime")&&!key.equals("phoneTime")&&!key.equals("imsTime"))k.append(key).append('=').append(state.get(key)).append(';');return k.toString();}
 void updateMessage(){if(notice!=null){notice.setVisibility(message.isEmpty()?View.GONE:View.VISIBLE);notice.setText(message.length()>180?message.substring(0,180)+"…":message);}}
 void quickSettings(){startActivity(new android.content.Intent().setClassName(this,Contract.PACKAGE+".MainActivity"));}
 void query(){tab=2;render();job(()->coordinator.query(),null);}
 void job(Job task,Runnable after){
  if(working||!Coordinator.busy.compareAndSet(false,true)){toast("操作进行中");return;}
  working=true;boolean queued=false;
  try{
   message="正在处理…";render();
   Coordinator.WORK.execute(()->{
    String error=null;
    try{task.run();}catch(Exception e){error=e.getMessage()==null?e.toString():e.getMessage();}
    finally{Coordinator.busy.set(false);}
    final String result=error,completion=coordinator.completionMessage();
    runOnUiThread(()->{
     working=false;if(isFinishing())return;
     message=result==null?completion:result;render();
     if(result==null&&after!=null)after.run();
    });
   });
   queued=true;
  }finally{if(!queued){working=false;Coordinator.busy.set(false);}}
 }
 LinearLayout sheet(String title){dismiss();Dialog d=new Dialog(this);LinearLayout outer=column();outer.setPadding(dp(22),dp(14),dp(22),dp(18));outer.setBackground(shape(cardColor,24));LinearLayout header=row();TextView t=new TextView(this);t.setText(title);t.setTextColor(ink);t.setTextSize(20);t.setTypeface(null,Typeface.BOLD);header.addView(t,new LinearLayout.LayoutParams(0,-2,1));Button close=new Button(this);close.setText("关闭");close.setTextColor(accent);close.setBackground(shape(soft,12));header.addView(close,new LinearLayout.LayoutParams(dp(70),dp(48)));close.setOnClickListener(v->dismiss());outer.addView(header);ScrollView sc=new ScrollView(this);LinearLayout content=column();content.setPadding(0,dp(12),0,0);sc.addView(content);outer.addView(sc,new LinearLayout.LayoutParams(-1,-2));d.setContentView(outer);d.setOnDismissListener(v->{if(activeDialog==d)activeDialog=null;});d.show();Window w=d.getWindow();w.setBackgroundDrawableResource(android.R.color.transparent);w.setGravity(Gravity.BOTTOM);w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);w.setLayout(-1,Math.min(dp(650),getResources().getDisplayMetrics().heightPixels-dp(85)));activeDialog=d;return content;}
 void dismiss(){if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}}
 void toast(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
 void closeWfc(int s){job(()->{Bundle q=new Bundle();q.putInt("mask",1<<s);Contract.call(this,"close",q);coordinator.wfc(s,false,coordinator.state().getLong("epoch"));},null);}
 void begin(int selected){if(working||Coordinator.busy.get()){toast("操作进行中");return;}state=Contract.call(this,"snapshot",null);Bundle proposed=ui();if(selected>=0&&!proposed.getBoolean(Contract.k(selected,"wfc"))){draft(selected,"wfc",true);proposed=ui();}
  boolean apply=selected<0||state.getBoolean("hasDraft")||state.getBoolean("override")||!state.getBoolean("enabled");int mask=apply?Contract.mask(proposed,"wfc"):1<<selected;
  if(Contract.VENUS&&!StatusViewModel.live(state)){toast("等待电话服务连接");return;}
  if(mask==0){job(()->{Contract.call(this,"overrideClear",null);coordinator.apply(false);},null);return;}
  final boolean all=apply;final int targets=mask;boolean cached=true;for(int s=0;s<2;s++)if((mask&(1<<s))!=0&&(!state.containsKey(Contract.k(s,"countrySnapshot"))||!state.containsKey(Contract.k(s,"smsKeySnapshot"))))cached=false;
  if(Contract.VENUS){
   if(!StatusViewModel.live(state)){toast("等待电话服务连接");return;}
   for(int s=0;s<2;s++)if((mask&(1<<s))!=0){
    String k=Contract.k(s,"");
    if(state.getInt(k+"subId",-1)<0||state.getString(k+"identity","").isEmpty()||
       CountryPolicy.normalize(state.getString(k+"simCountry","")).isEmpty()){
     toast("等待卡 "+(s+1)+" 的 SIM 和归属地区就绪");return;
    }
   }
   confirm(targets,all);return;
  }
  if(cached)confirm(targets,all);else job(()->coordinator.query(),()->confirm(targets,all));
 }
 void confirm(int mask,boolean all){state=Contract.call(this,"snapshot",null);final Bundle captured=new Bundle(state);final Bundle proposed=ui();LinearLayout content=sheet(all?"应用方案并开启":"确认开启 VoWiFi");if(all)for(int s=0;s<2;s++)kv(content,"卡 "+(s+1), (proposed.getBoolean(Contract.k(s,"cell"))?"允许蜂窝":"关闭蜂窝")+" / "+(proposed.getBoolean(Contract.k(s,"wfc"))?"允许 VoWiFi":"关闭 VoWiFi"));
  final Bundle[] choices=new Bundle[2];for(int s=0;s<2;s++)if((mask&(1<<s))!=0){final int selected=s;String k=Contract.k(s,"");Bundle p=profile(s);choices[s]=p;LinearLayout c=card(content);title(c,"卡 "+(s+1)+" · "+state.getString(k+"simName",""));kv(c,"国家码",StatusViewModel.countryPlan(p,s));kv(c,"最近实际",state.getString(k+"countryRaw","").isEmpty()?state.getString(k+"countrySnapshot","未读取"):state.getString(k+"countryRaw"));kv(c,"IMS",StatusViewModel.imsPlan(p,s));kv(c,"保护",StatusViewModel.protection(proposed,s));kv(c,"恢复",StatusViewModel.recovery(proposed,s));text(c,"上次查询："+StatusViewModel.stamp(state.getLong(k+"snapshotTime")),12,muted);action(c,"修改国家码 / IMS 方案","",()->{dismiss();tab=1;setSlot(selected);});}
  if(Coordinator.activation(captured,mask,false)==VenusActivation.REOPEN)text(content,SINGLE_SIM_NOTICE,13,accent);
  button(content,"刷新实际状态",false,()->{dismiss();job(()->coordinator.query(),()->confirm(mask,all));});button(content,"确认并开启",true,()->{dismiss();job(()->{
   Bundle current=coordinator.state();if(current.getLong("epoch")!=captured.getLong("epoch")||current.getLong("editRevision")!=captured.getLong("editRevision"))throw new IllegalStateException("网络或配置已变化，请重新确认");
   Bundle[] requests=new Bundle[2];for(int s=0;s<2;s++)if(choices[s]!=null){String k=Contract.k(s,"");if(!captured.getString(k+"identity","").equals(current.getString(k+"identity","")))throw new IllegalStateException("SIM 已变化，请重新确认");Bundle p=choices[s],q=new Bundle();q.putInt("slot",s);q.putString("identity",captured.getString(k+"identity",""));for(String field:new String[]{"fixCountry","country","overwrite","master","home","roaming"})if(p.containsKey(k+field))ConfigProvider.put(q,field,p.get(k+field));q.putBoolean("fixCountry",p.getBoolean(k+"fixCountry",true));q.putBoolean("overwrite",p.getBoolean(k+"overwrite",false));q.putInt("master",p.getInt(k+"master",p.getInt(k+"snapshotMaster",1)));q.putInt("home",p.getInt(k+"home",p.getInt(k+"snapshotHome",5)));q.putInt("roaming",p.getInt(k+"roaming",p.getInt(k+"snapshotRoaming",5)));
    if(Contract.VENUS){q.putBoolean("overwrite",false);q.putBoolean("keepSms",true);q.putString("acceptedCountry","");requests[s]=q;continue;}
    if(!q.getBoolean("fixCountry")){NativeTools.Country actual=NativeTools.country(this,s);if(actual.valid().isEmpty()||!actual.valid().equals(captured.getString(k+"countryRaw","")))throw new IllegalStateException("国家码已变化或未读取，请刷新后确认");q.putString("acceptedCountry",actual.valid());}
    if(!q.getBoolean("overwrite")){SmsModel actual=NativeTools.sms(this,s);if(!actual.present||!NativeTools.smsKey(actual).equals(captured.getString(k+"smsKeySnapshot","")))throw new IllegalStateException("IMS 能力已变化或未读取，请刷新后确认");q.putBoolean("keepSms",true);q.putString("acceptedSms",NativeTools.smsKey(actual));}requests[s]=q;
   }
   Bundle checked=coordinator.state();if(checked.getLong("epoch")!=captured.getLong("epoch")||checked.getLong("editRevision")!=captured.getLong("editRevision"))throw new IllegalStateException("配置已变化，请重新确认");for(Bundle q:requests)if(q!=null){q.putLong("expectedEpoch",captured.getLong("epoch"));q.putLong("editRevision",captured.getLong("editRevision"));Contract.call(this,"confirm",q);}
   Bundle guard=new Bundle();guard.putLong("expectedEpoch",captured.getLong("epoch"));guard.putLong("editRevision",captured.getLong("editRevision"));if(all){Contract.call(this,"overrideClear",guard);coordinator.apply(true);}else{Bundle q=new Bundle(guard);q.putInt("mask",mask);Bundle active=Contract.call(this,"activate",q);coordinator.prepareBatch(mask,active.getLong("epoch"),false);}
  },null);});
 }
}
