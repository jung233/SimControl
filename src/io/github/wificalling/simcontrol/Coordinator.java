package io.github.wificalling.simcontrol;
import android.content.Context;
import android.os.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class Coordinator {
 static final ExecutorService WORK=Executors.newSingleThreadExecutor();
 static final AtomicBoolean busy=new AtomicBoolean();
 interface Progress{void show(String text);}
 private final Context context;private final Progress progress;
 Coordinator(Context c,Progress p){context=c.getApplicationContext();progress=p;}
 Bundle state(){return Contract.call(context,"snapshot",null);}
 void phase(int s,String text){ActivationTrace.write(context,s,"phase="+text);Bundle b=new Bundle();b.putString(Contract.k(s,"phase"),text);Contract.call(context,"report",b);progress.show("卡 "+(s+1)+"："+text);}
 static VenusActivation activation(Bundle b,int mask,boolean automatic){
  return VenusActivation.select(Contract.VENUS&&"OS2.0.3.0.UKBMIXM".equals(Build.VERSION.INCREMENTAL),
    mask,b.getInt("s0.subId",-1),b.getInt("s1.subId",-1),
    b.getInt("s1.simState",-1)==android.telephony.TelephonyManager.SIM_STATE_ABSENT,
    automatic&&!b.getBoolean("venusFollow"));
 }
 private int awaitingRegistration;
 String completionMessage(){
  int pending=awaitingRegistration;
  awaitingRegistration=0;
  if(pending==0)return "操作完成";
  return (pending==3?"双卡":"卡 "+(pending==1?1:2))+"蜂窝已关闭 · 等待运营商注册 Wi-Fi 通话";
 }
 void venusAttempt(long epoch,boolean force,boolean dns)throws Exception{
  prepareBatch(1,epoch,false,dns?VenusActivation.REOPEN:force?VenusActivation.SYNC:VenusActivation.READ_ONLY);
 }
 void restoreVenus(long epoch)throws Exception{
   checkVenusOffline(epoch);
   String iso=NativeTools.venusCountry(context,"restore");
   checkVenusOffline(epoch);
   phase(0,"卡 1 持久地区已回读 "+iso);
   query();
 }
 private void checkVenusOffline(long epoch)throws Exception{
  check(epoch);Bundle current=state();
  if(!current.getBoolean("airplane")||current.getInt("s0.radio",-1)!=0||current.getInt("s1.subId",-1)>=0
    ||current.getInt("s1.simState",-1)!=android.telephony.TelephonyManager.SIM_STATE_ABSENT)
   throw new IllegalStateException("等待卡 1 单卡飞行模式 · 飞行="+current.getBoolean("airplane")
       +" · 无线电="+current.getInt("s0.radio",-1)+" · 卡 2="+current.getInt("s1.subId",-1));
  String nas=NativeTools.servingNetwork(context,0);
  check(epoch);
  if(!"已脱网".equals(nas))throw new IllegalStateException("等待基带确认脱网 · "+nas);
 }
 private void checkCountry(long epoch,Bundle initial,String stage,boolean syncSim)throws Exception{
  checkSession(0,epoch,initial);
  checkVenusOffline(epoch);
  String before=NativeTools.venusCountry(context,"read");
  checkSession(0,epoch,initial);
  String target=CountryPolicy.normalize(initial.getString("s0.simCountry",""));
  Bundle live=state();
  boolean sync=syncSim&&!live.getBoolean("s0.imsRegistered")&&!live.getBoolean("s0.wfcAvailable");
  String after=sync&&!target.equals(before)?NativeTools.venusCountry(context,target):before;
  ActivationTrace.write(context,0,stage+" EFS="+before+" -> "+after);
  QueryStore.recordEfs(context,this,initial,0,after);
  if(sync&&!target.equals(after))throw new IllegalStateException("持久地区回读 "+after);
  checkSession(0,epoch,initial);
 }
 void check(long epoch)throws Exception{Bundle b=state();if(b.getLong("epoch")!=epoch||b.getBoolean("override"))throw new IllegalStateException("操作已取消，请重新确认");if(SystemClock.elapsedRealtime()-b.getLong("phoneTime",0)>5000||b.getInt("phonePid",-1)<1)throw new IllegalStateException("电话服务尚未连接");}
 void radio(long epoch)throws Exception{
  check(epoch);Bundle b=state();int wfcMask=Contract.mask(b,"wfc"),radioMask=Contract.mask(b,"cell");
  Policy.Plan plan=new Policy.Plan(Contract.VENUS?Policy.exclusiveRadio(radioMask,wfcMask):radioMask,wfcMask);
  for(int s=0;s<2;s++)if((plan.wfcMask&(1<<s))==0&&(!Contract.VENUS||b.getInt(Contract.k(s,"subId"),-1)>=0))wfc(s,false,epoch);
  progress.show("正在应用蜂窝与 Wi-Fi 配置…");
  Bundle q=new Bundle();q.putInt("mask",plan.radioMask);q.putBoolean("airplane",plan.airplane);q.putInt("wifi",plan.wifi);Rpc.request(context,"phone","radio",-1,q,epoch);check(epoch);
  long end=SystemClock.elapsedRealtime()+30000;
  while(SystemClock.elapsedRealtime()<end){check(epoch);b=state();boolean matches=true;for(int s=0;s<2;s++)if(b.getInt(Contract.k(s,"simState"),-1)!=android.telephony.TelephonyManager.SIM_STATE_ABSENT&&b.getInt(Contract.k(s,"radio"),-1)!=((plan.radioMask>>s)&1))matches=false;if(matches)return;Thread.sleep(500);}
  throw new IllegalStateException("蜂窝状态尚未达到配置目标，请查询状态");
 }
 void wfc(int s,boolean on,long epoch)throws Exception{Bundle args=new Bundle();args.putBoolean("on",on);args.putString("identity",state().getString(Contract.k(s,"identity"),""));Rpc.request(context,"phone","wfc",s,args,epoch);}
 void prepare(int slot,long epoch,boolean automatic)throws Exception{prepareBatch(1<<slot,epoch,automatic);}
 void prepareBatch(int mask,long epoch,boolean automatic)throws Exception{
  prepareBatch(mask,epoch,automatic,null);
 }
 private void prepareBatch(int mask,long epoch,boolean automatic,VenusActivation explicit)throws Exception{
  check(epoch);Bundle sampled=state();
  VenusActivation plan=explicit==null?activation(sampled,mask,automatic):explicit;
  boolean verifyCountry=plan.checkCountry,temporaryDns=plan.temporaryDns;
  if(verifyCountry&&sampled.containsKey("venusIdle")&&!sampled.getBoolean("venusIdle"))
   throw new IllegalStateException("等待通话结束");
  if(automatic&&verifyCountry&&(sampled.getBoolean("s0.wfcAvailable")||sampled.getBoolean("s0.imsRegistered")))return;
  if(!sampled.getBoolean("wifiReconnectReady"))throw new IllegalStateException("请重启手机以加载 Wi-Fi 重连与保护豁免");
  if(mask<1||mask>3)throw new IllegalArgumentException("mask");
  if(!sampled.getBoolean("wifi"))throw new IllegalStateException("请先连接 Wi-Fi");
  String[] targets=new String[2];int opened=0,verifiedMask=0;
  for(int slot=0;slot<2;slot++)if((mask&(1<<slot))!=0){String k=Contract.k(slot,"");
   if(!sampled.getBoolean(k+"wfc")||!Contract.bound(sampled,slot)||!sampled.getBoolean(k+"imsSender"))throw new IllegalStateException("请确认此 SIM 的国家码与 IMS 方案");
   if(Contract.blocked(sampled,slot))throw new IllegalStateException("等待保护条件解除");
   boolean fix=sampled.getBoolean(k+"fixCountry",true);String target=CountryPolicy.normalize(fix?sampled.getString(k+"country",""):sampled.getString(k+"acceptedCountry",""));
   if(fix&&target.isEmpty())target=CountryPolicy.normalize(sampled.getString(k+"simCountry",""));
   if(target.isEmpty()&&(fix||!Contract.VENUS))throw new IllegalStateException("请确认有效国家码");targets[slot]=target;
  }
  try{
   for(int slot=0;slot<2;slot++)if((mask&(1<<slot))!=0){String k=Contract.k(slot,"");
    checkSession(slot,epoch,sampled);if(automatic&&sampled.getBoolean(k+"paused"))verifyRestore(slot,sampled);
    if(Contract.VENUS){
     phase(slot,"正在关闭本卡蜂窝并核验无线电状态…");
     Bundle request=new Bundle();request.putString("identity",sampled.getString(k+"identity",""));
     Rpc.request(context,"phone","wifiOnly",slot,request,epoch);
     long until=SystemClock.elapsedRealtime()+15000;
     while(SystemClock.elapsedRealtime()<until){
      check(epoch);Bundle live=state();
      if(live.getInt(k+"radio",-1)==0&&(!verifyCountry||live.getBoolean("airplane"))&&live.getBoolean("wifi"))break;
      Thread.sleep(300);
     }
     checkSession(slot,epoch,sampled);
     if(state().getInt(k+"radio",-1)!=0)throw new IllegalStateException("等待本卡蜂窝关闭超时");
     if(verifyCountry){
      checkVenusOffline(epoch);
      if(state().getBoolean("s0.wfcUser")){
       wfc(0,false,epoch);
       long end=SystemClock.elapsedRealtime()+8000;
       while(state().getBoolean("s0.wfcUser")||state().getBoolean("s0.wfcAvailable")){
        checkSession(0,epoch,sampled);
        if(SystemClock.elapsedRealtime()>=end)throw new IllegalStateException("等待上一次 Wi-Fi 通话关闭超时");
        Thread.sleep(250);
       }
      }
      if(temporaryDns)applyWifiPreferences(epoch,sampled);
      checkCountry(epoch,sampled,"before-wfc",plan.syncSim);
     }
    }
    phase(slot,"正在启动 VoWiFi…");opened|=1<<slot;wfc(slot,true,epoch);
    if(Contract.VENUS){
     checkSession(slot,epoch,sampled);
     if(sampled.getBoolean(k+"fixCountry",true)){
      phase(slot,"正在向 IMS 提交国家码 "+targets[slot]);
      sendCountry(slot,sampled.getString(k+"identity",""),targets[slot],epoch);
      if(verifyCountry)checkCountry(epoch,sampled,"after-ims",plan.syncSim);
     }
     checkSession(slot,epoch,sampled);
     continue;
    }
    boolean ready=false;long end=SystemClock.elapsedRealtime()+30000;
    while(SystemClock.elapsedRealtime()<end){checkSession(slot,epoch,sampled);
     if(sampled.getBoolean(k+"fixCountry",true)){phase(slot,"正在更新国家码 "+targets[slot]+"…");sendCountry(slot,sampled.getString(k+"identity",""),targets[slot],epoch);}
     NativeTools.Country country=NativeTools.country(context,slot);checkSession(slot,epoch,sampled);cacheCountry(slot,country,sampled);
     if(targets[slot].equals(country.valid())){ready=true;break;}
     if(!sampled.getBoolean(k+"fixCountry",true))throw new IllegalStateException("启动后国家码变化，请刷新并重新确认");Thread.sleep(2000);
    }
    if(!ready)throw new IllegalStateException("国家码未实际读回 "+targets[slot]);
    finishSms(slot,epoch,sampled);
   }
   // Wi-Fi is shared: all selected SIMs are prepared before a single reconnect.
   if(!Contract.VENUS)for(int slot=0;slot<2;slot++)if((mask&(1<<slot))!=0){
    checkSession(slot,epoch,sampled);NativeTools.Country country=NativeTools.country(context,slot);SmsModel sms=NativeTools.sms(context,slot);checkSession(slot,epoch,sampled);cacheCountry(slot,country,sampled);cacheSms(slot,sms,sampled);
    if(!targets[slot].equals(country.valid()))throw new IllegalStateException("重连前国家码已变化");requireSms(slot,sms,sampled);
   }
   int owner=(mask&1)!=0?0:1;Bundle request=new Bundle();request.putString("identity",sampled.getString(Contract.k(owner,"identity"),""));
   request.putBoolean("temporaryDns",temporaryDns);
   phase(owner,Contract.VENUS?"同卡蜂窝已关闭，正在重连当前 Wi-Fi…":"配置已核验，正在重连当前 Wi-Fi…");Rpc.request(context,"phone","wifiReconnect",owner,request,epoch);
   if(verifyCountry)checkCountry(epoch,sampled,"after-wifi",plan.syncSim);
   long wifiHandle=state().getLong("networkId");
   if(temporaryDns)ensureDns(epoch,sampled,wifiHandle);
   if(temporaryDns&&sampled.getBoolean("venusRepair"))repairRoaming(epoch,sampled,wifiHandle);
   for(int slot=0;slot<2;slot++)if((mask&(1<<slot))!=0){String k=Contract.k(slot,"");
    if(Contract.VENUS&&!verifyCountry&&sampled.getBoolean(k+"fixCountry",true)){
     checkSession(slot,epoch,sampled);
     String stored="";
     try{stored=NativeTools.efs(context,slot);}catch(Exception e){ActivationTrace.write(context,slot,"EFS: "+e.getMessage());}
     if(!stored.isEmpty()&&!stored.equalsIgnoreCase(targets[slot])){
      checkSession(slot,epoch,sampled);
      phase(slot,"Wi-Fi 重连后正在同步 IMS 国家码 "+targets[slot]);
      sendCountry(slot,sampled.getString(k+"identity",""),targets[slot],epoch);
     }
    }
    phase(slot,"Wi-Fi 已重连，等待 VoWiFi 恢复…");boolean ready=false;long end=SystemClock.elapsedRealtime()+45000;
    long followup=end-30000;
    boolean retried=false;
    while(SystemClock.elapsedRealtime()<end){checkSession(slot,epoch,sampled);Bundle current=state();
     if(verifyCountry&&SystemClock.elapsedRealtime()>=followup){
      checkCountry(epoch,sampled,"wait-15s",plan.syncSim);followup=Long.MAX_VALUE;
      if(temporaryDns&&!current.getBoolean(k+"imsRegistered")&&!current.getBoolean(k+"wfcAvailable")){
       Bundle beforeRetry=new Bundle();beforeRetry.putString("identity",sampled.getString(k+"identity",""));
       boolean queried=false;
       try{Rpc.request(context,"ims","networkStatus",slot,beforeRetry,epoch);queried=true;}
       catch(Exception stale){checkSession(slot,epoch,sampled);}
       checkSession(slot,epoch,sampled);
       current=state();
       if(VenusActivation.canRetry(queried&&StatusViewModel.networkImsFresh(current,slot),
          current.getInt(k+"networkImsState",-1),current.getBoolean(k+"imsRegistered"),current.getBoolean(k+"wfcAvailable"))){
        // An IWLAN bearer can already be connected while the IMS query still returns state 2.
        ensureDns(epoch,sampled,wifiHandle);
        retried=true;
       }
      }
     }
     if(current.getBoolean(k+"wfcAvailable")||Contract.VENUS&&!current.containsKey(k+"networkImsTime")){
      Bundle query=new Bundle();query.putString("identity",sampled.getString(k+"identity",""));
      try{Rpc.request(context,"ims","networkStatus",slot,query,epoch);current=state();ready=StatusViewModel.networkImsFresh(current,slot)&&current.getInt(k+"networkImsState",-1)==1&&current.getInt(k+"networkImsRat",-1)==18;}catch(Exception transientState){checkSession(slot,epoch,sampled);}
      if(ready&&current.getBoolean(k+"wfcAvailable"))break;
      ready=false;
     }Thread.sleep(500);
    }
    if(verifyCountry&&ready){
     String nas=NativeTools.servingNetwork(context,0);
     ActivationTrace.write(context,0,"IWLAN NAS="+nas+" radio="+state().getInt("s0.radio",-1));
     if(!"已脱网".equals(nas))throw new IllegalStateException("基带驻网核验结果为 "+nas);
    }
    if(verifyCountry)checkCountry(epoch,sampled,"registration-check",plan.syncSim);
    if(retried)ActivationTrace.write(context,slot,"DNS rechecked, WFC retained, registered="+ready);
    if(!ready&&Contract.VENUS&&state().getBoolean(k+"wfcUser")&&state().getInt(k+"radio",-1)==0){
     checkSession(slot,epoch,sampled);
     QueryStore.query(context,this,progress);
     checkSession(slot,epoch,sampled);
     awaitingRegistration|=1<<slot;
     phase(slot,"蜂窝已关闭 · 等待 IMS 注册 Wi-Fi 通话");
     continue;
    }
    if(!ready)throw new IllegalStateException("Wi-Fi 已重连，VoWiFi 尚未恢复");
    // A reconnect is followed by verification only; never silently write or reconnect again.
    for(int read=0;read<3;read++){checkSession(slot,epoch,sampled);
     if(Contract.VENUS){
      Bundle q=new Bundle();q.putString("identity",sampled.getString(k+"identity",""));
      Rpc.request(context,"ims","networkStatus",slot,q,epoch);
      Bundle current=state();
      if(!StatusViewModel.networkImsFresh(current,slot)||current.getInt(k+"networkImsState",-1)!=1
         ||current.getInt(k+"networkImsRat",-1)!=18||!current.getBoolean(k+"wfcAvailable"))
       throw new IllegalStateException("IMS 已切换承载网络，请刷新");
      if(read<2)Thread.sleep(2000);
      continue;
     }
     NativeTools.Country country=NativeTools.country(context,slot);SmsModel sms=NativeTools.sms(context,slot);checkSession(slot,epoch,sampled);cacheCountry(slot,country,sampled);cacheSms(slot,sms,sampled);
     if(!targets[slot].equals(country.valid()))throw new IllegalStateException("Wi-Fi 重连后国家码读回不一致");requireSms(slot,sms,sampled);if(read<2)Thread.sleep(2000);
    }
    if(!state().getBoolean(k+"wfcAvailable"))throw new IllegalStateException("核验后 VoWiFi 尚未可用");
    verifiedMask|=1<<slot;
   }
   for(int slot=0;slot<2;slot++)if((mask&(1<<slot))!=0){
    if(Contract.VENUS&&(verifiedMask&(1<<slot))==0)continue;
    Bundle mark=new Bundle();mark.putInt("slot",slot);Contract.call(context,"recovered",mark);ActivationTrace.write(context,slot,"complete after_wifi_reconnect country="+targets[slot]);phase(slot,Contract.VENUS?"VoWiFi 已注册，连续三次确认 IWLAN":"VoWiFi 已恢复，国家码与 IMS 能力已核验");}
  }catch(Exception failure){
   long closingEpoch=epoch;boolean canClose=state().getLong("epoch")==epoch;
   for(int slot=0;slot<2;slot++)if((opened&(1<<slot))!=0){ActivationTrace.write(context,slot,"failure-before-close="+failure.getMessage());
    if(canClose)try{Bundle stop=new Bundle();stop.putInt("slot",slot);stop.putLong("expectedEpoch",closingEpoch);stop.putString("identity",sampled.getString(Contract.k(slot,"identity"),""));stop.putString("reason",failure.getMessage());Bundle stopped=Contract.call(context,"preparationFailed",stop);
     canClose=stopped.getBoolean("stopped");if(canClose){closingEpoch=stopped.getLong("epoch");wfc(slot,false,closingEpoch);}
    }catch(Exception close){failure.addSuppressed(close);}
   }
   throw failure;
  }
 }
 private void requireSms(int slot,SmsModel sms,Bundle sampled){String k=Contract.k(slot,"");boolean matches=sampled.getBoolean(k+"overwrite")?SmsActivation.matches(sms,sampled.getInt(k+"master",1),sampled.getInt(k+"home",0),sampled.getInt(k+"roaming",0)):sms.present&&NativeTools.smsKey(sms).equals(sampled.getString(k+"acceptedSms",""));if(!matches)throw new IllegalStateException("IMS 能力读回不一致，请查询状态");}
 private boolean repairReady(long epoch,Bundle initial,long handle)throws Exception{
  checkSession(0,epoch,initial);
  Bundle b=state();
  return b.getBoolean("venusRepair")&&b.getBoolean("venusIdle")&&b.getBoolean("s0.wfcUser")&&
    !b.getBoolean("s0.wfcAvailable")&&!b.getBoolean("s0.imsRegistered")&&
    b.getBoolean("airplane")&&b.getInt("s0.radio",-1)==0&&handle!=0&&b.getLong("networkId")==handle&&
    activation(b,1,false)==VenusActivation.REOPEN;
 }
 private void repairRoaming(long epoch,Bundle initial,long handle)throws Exception{
  if(!repairReady(epoch,initial,handle))return;
  checkVenusOffline(epoch);
  String iso=CountryPolicy.normalize(initial.getString("s0.simCountry",""));
  if(!repairReady(epoch,initial,handle))return;
  boolean changed=NativeTools.enableRoaming(context,iso);
  ActivationTrace.write(context,0,"roaming verified changed="+changed);
  if(!changed||!repairReady(epoch,initial,handle))return;
  phase(0,"漫游开关已校验，正在刷新卡 1…");
  NativeTools.refreshSlot(context,iso);
  ActivationTrace.write(context,0,"slot 1 refresh acknowledged");
 }
 private void ensureDns(long epoch,Bundle initial,long handle)throws Exception{
  checkSession(0,epoch,initial);
  if(handle==0||state().getLong("networkId")!=handle)throw new IllegalStateException("Wi-Fi 已切换，请重新确认");
  String cmd="CLASSPATH="+NativeTools.quote(context.getApplicationInfo().sourceDir+
     ":/apex/com.android.tethering/javalib/service-connectivity.jar")+
     " app_process /system/bin io.github.wificalling.simcontrol.venus.VenusDns test "+handle;
  NativeTools.Output dns=NativeTools.shell(cmd);
  ActivationTrace.write(context,0,"DNS result="+dns.code+" "+dns.text.trim());
  checkSession(0,epoch,initial);
  if(state().getLong("networkId")!=handle)throw new IllegalStateException("Wi-Fi 已切换，请重新确认");
  if(dns.code==0)phase(0,"已解析 SIM 运营商网关，等待注册…");
  else phase(0,"保留当前网络 DNS，继续检查注册…");
 }
 private void applyWifiPreferences(long epoch,Bundle initial)throws Exception{
  checkSession(0,epoch,initial);
  int sub=initial.getInt("s0.subId",-1);
  String cmd="CLASSPATH="+NativeTools.quote(context.getApplicationInfo().sourceDir)
    +" app_process /system/bin io.github.wificalling.simcontrol.venus.VenusBridge wifi-only "+sub;
  NativeTools.Output r=NativeTools.shell(cmd);
  checkSession(0,epoch,initial);
  if(r.code!=0||!Arrays.asList(r.text.split("\\r?\\n")).contains("wifi-only-ready="+sub))
   throw new IllegalStateException("请核对卡 1 的本地仅 Wi-Fi 和漫游 Wi-Fi 通话设置");
  ActivationTrace.write(context,0,"Wi-Fi only and roaming confirmed");
 }
 private void checkSession(int slot,long epoch,Bundle initial)throws Exception{
  check(epoch);Bundle now=state();String k=Contract.k(slot,"");
  if(Contract.VENUS&&!VenusActivation.sameSubscription(initial.getInt(k+"subId",-1),now.getInt(k+"subId",-1),
      initial.getString(k+"identity"),now.getString(k+"identity")))throw new IllegalStateException("SIM 已变化，请重新确认");
  if(Contract.VENUS&&!CountryPolicy.sameHome(initial.getString(k+"simCountry"),now.getString(k+"simCountry")))
   throw new IllegalStateException("SIM 归属地区已变化，请重新确认");
  if(!initial.getString(k+"identity","").equals(now.getString(k+"identity",""))||initial.getInt("imsPid",-1)!=now.getInt("imsPid",-2)||initial.getLong(k+"imsHalEpoch",-1)!=now.getLong(k+"imsHalEpoch",-2)||!now.getBoolean(k+"intent")||!now.getBoolean(k+"wfc")||Contract.blocked(now,slot)||!now.getBoolean("wifi"))throw new IllegalStateException("IMS 或网络条件已变化，停止操作");
 }
 private SmsModel finishSms(int s,long epoch,Bundle initial)throws Exception{
  String k=Contract.k(s,"");phase(s,"正在核验启动后的 IMS 短信与能力…");NativeTools.Guard guard=()->checkSession(s,epoch,initial);
  return SmsActivation.settle(new SmsActivation.Session(){
   public void check()throws Exception{guard.check();}
   public SmsModel read()throws Exception{guard.check();SmsModel value=NativeTools.sms(context,s);guard.check();cacheSms(s,value,initial);return value;}
   public SmsModel apply()throws Exception{phase(s,"正在写入并同步已确认的 IMS 方案…");SmsModel value=NativeTools.applySms(context,s,initial.getInt(k+"master",1),initial.getInt(k+"home",0),initial.getInt(k+"roaming",0),guard);guard.check();cacheSms(s,value,initial);return value;}
   public void pause()throws Exception{Thread.sleep(2000);guard.check();}
  },initial.getBoolean(k+"overwrite"),initial.getInt(k+"master",1),initial.getInt(k+"home",0),initial.getInt(k+"roaming",0),initial.getString(k+"acceptedSms",""));
 }
 void cacheCountry(int s,NativeTools.Country c,Bundle initial){ActivationTrace.write(context,s,"country dynamic="+c.dynamic+" cached="+c.stored);Bundle q=QueryStore.start(initial,s);QueryStore.country(q,s,c,initial);Contract.call(context,"snapshotCache",q);}
 void cacheSms(int s,SmsModel sms,Bundle initial){ActivationTrace.write(context,s,"sms="+SmsActivation.key(sms));Bundle q=QueryStore.start(initial,s);QueryStore.sms(q,s,sms,initial);Contract.call(context,"snapshotCache",q);}
 private void sendCountry(int s,String id,String target,long epoch)throws Exception{check(epoch);Bundle q=new Bundle();q.putString("country",target);q.putString("identity",id);Rpc.request(context,"ims","country",s,q,epoch);check(epoch);}

 void verifyRestore(int s,Bundle b)throws Exception{
  String k=Contract.k(s,"");if(!b.getBoolean(k+"paused")||!b.getBoolean(k+"intent")||Contract.blocked(b,s)||b.getBoolean("override"))throw new IllegalStateException("自动恢复条件已改变");
  int mode=b.getInt(k+"recovery");if(mode==Policy.SSID){String target=b.getString(k+"ssid","");if(target.isEmpty()||!target.equals(b.getString("ssid","")))throw new IllegalStateException("等待连接指定 Wi-Fi");}
  else if(mode==Policy.PUBLIC_IP){PublicIp.Result result=PublicIp.query(context,b.getString(k+"ip",""),b.getString(k+"ip4Service",PublicIp.V4),b.getString(k+"ip6Service",PublicIp.V6));reportIp(s,result);if(!PublicIp.same(result.ip,b.getString(k+"ip",""))||result.network!=state().getLong("networkId"))throw new IllegalStateException("Wi-Fi 公网 IP 未匹配");}
  else throw new IllegalStateException("等待手动恢复");
 }
 void reportIp(int s,PublicIp.Result r){Bundle b=new Bundle();b.putString(Contract.k(s,"lastIp"),r.ip);b.putLong(Contract.k(s,"ipTime"),System.currentTimeMillis());b.putLong(Contract.k(s,"ipNetwork"),r.network);Contract.call(context,"report",b);}
 void cache(int s,NativeTools.Country country,SmsModel sms,Bundle sampled){Bundle cache=QueryStore.start(sampled,s);QueryStore.country(cache,s,country,sampled);QueryStore.sms(cache,s,sms,sampled);Contract.call(context,"snapshotCache",cache);}
 void apply(boolean enable)throws Exception{
  Bundle before=state();if(enable&&!before.getBoolean("wifiReconnectReady"))throw new IllegalStateException("请重启手机以加载 Wi-Fi 重连与保护豁免");
  long epoch=before.getLong("epoch");radio(epoch);if(!enable){progress.show("双卡网络配置已应用");return;}
  Bundle current=state();int mask=Contract.mask(current,"wfc")&Contract.mask(current,"intent");if(mask!=0)prepareBatch(mask,epoch,false);progress.show("配置已应用，请查询状态");
 }
 String query()throws Exception{QueryStore.query(context,this,progress);return "查询完成";}
 static String summary(Bundle b){
  StringBuilder t=new StringBuilder("查询时间：").append(java.text.DateFormat.getDateTimeInstance().format(new Date())).append("\n当前模式：").append(b.getBoolean("override")?"普通飞行模式":b.getBoolean("enabled")?"已应用双卡方案":"等待应用方案");
  t.append("\n实际飞行模式：").append(b.containsKey("airplane")?b.getBoolean("airplane"):"未读取").append("；Wi-Fi 开关：").append(b.containsKey("wifiEnabled")?b.getBoolean("wifiEnabled"):"未读取");t.append("\nWi-Fi：").append(b.getBoolean("wifi")?b.getString("ssid","已连接"):"未连接").append("\n默认数据 subId：").append(b.getInt("defaultData",-1));
  for(int s=0;s<2;s++){String k=Contract.k(s,"");t.append("\n\n卡 ").append(s+1).append(" · ").append(b.getString(k+"operator","等待电话服务")).append("\nsubId：").append(b.getInt(k+"subId",-1)).append("；SIM：").append(b.getInt(k+"simState",-1));
   for(String key:new String[]{"cell","wfc","data","wfcUser","wfcAvailable","imsRegistered"})t.append("\n").append(key).append("：").append(b.containsKey(k+key)?b.getBoolean(k+key):"未读取");
   t.append("\n无线电：").append(b.getInt(k+"radio",-1)).append("\n蜂窝服务：").append(b.getString(k+"wwan","未读取")).append("\nAndroid IMS 能力：").append(b.getString(k+"imsCapabilities","未读取")).append("\nSIM 国家码：").append(b.getString(k+"simCountry","未读取")).append("\n准备状态：").append(b.getString(k+"phase","等待操作")).append("\n保护：").append(b.getInt(k+"protection",2)).append("；恢复方式：").append(b.getInt(k+"recovery",0));
  }return t.append("\n\n电话 Hook 构建：").append(b.getString("phoneBuild","未读取")).append("\nHook PID：电话 ").append(b.getInt("phonePid",-1)).append(" / IMS ").append(b.getInt("imsPid",-1)).append(" / 系统界面 ").append(b.getInt("uiPid",-1)).toString();
 }
}
