package io.github.wificalling.simcontrol;
import android.content.*;
import android.net.*;
import android.net.wifi.WifiManager;
import android.os.*;
import android.provider.Settings;
import android.telephony.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.util.concurrent.*;
import java.util.*;
import java.lang.reflect.Member;
import de.robv.android.xposed.*;

final class PhoneRuntime {
 static final String BUILD=Contract.VENUS?"venus-android14-v3.4.2":"2026-11-13-sim13";
 private static int modemRadio(int slot){
  if(subscriptionId(slot)<0)return -1;
  Object ph=phone(slot);
  if(ph==null)return -1;
  int power;
  try{power=(Integer)XposedHelpers.callMethod(ph,"getRadioPowerState");}
  catch(Throwable missing){power=(Integer)XposedHelpers.callMethod(XposedHelpers.getObjectField(ph,"mCi"),"getRadioState");}
  return power==0||power==1?power:-1;
 }
 static volatile Context context; static ClassLoader loader; static volatile Bundle config=new Bundle();
 private static final java.util.concurrent.atomic.AtomicInteger approvals=new java.util.concurrent.atomic.AtomicInteger();
 static boolean approved(int s){return (approvals.get()&(1<<s))!=0;}
 static void approve(int s){approvals.updateAndGet(v->v|(1<<s));}
 static void deny(int s){approvals.updateAndGet(v->v&~(1<<s));}
 private static final long[] approvedHal={-1,-1};
 private static final String[] approvedIdentity={"",""};
 private static final PhoneCallScope internal=new PhoneCallScope();
 private static final ThreadLocal<Boolean> inCountryHook=new ThreadLocal<>();
 private static volatile String lastDetectorCountry="未检测";
 private static volatile boolean detectorBootRefreshed;private static volatile String lastDefaultNetIso="";
 private static final ScheduledExecutorService monitor=Executors.newSingleThreadScheduledExecutor();
 private static final ExecutorService controls=Executors.newSingleThreadExecutor();
 private static final ExecutorService wifiControls=Executors.newSingleThreadExecutor();
 private static final ExecutorService urgent=Executors.newSingleThreadExecutor();
 private static final Handler main=new Handler(Looper.getMainLooper());
 private static final Object dataLock=new Object(); private static final long[] dataGeneration={0,0};
 private static volatile Object telephonyService;
 private static volatile int subId0=-1,subId1=-1;
 private static final NetworkSwitchState networkSwitch=new NetworkSwitchState();
 private static int pendingData; private static boolean started;
 static void log(String s){XposedBridge.log("[SimControl] "+s);}
 static Object phone(int s){return XposedHelpers.callStaticMethod(XposedHelpers.findClass("com.android.internal.telephony.PhoneFactory",loader),"getPhone",s);}
 static Object ims(int s){return XposedHelpers.callStaticMethod(XposedHelpers.findClass("com.android.ims.ImsManager",loader),"getInstance",context,s);}
 private static boolean venus14(){return Contract.VENUS;}
 private static boolean internalPhoneCall(){return internal.active();}
 private static Object telephonyApi()throws Throwable{
  Object service=telephonyService;if(service!=null)return service;
  Class<?> api=XposedHelpers.findClass("com.android.internal.telephony.ITelephony",loader);
  Object handle=XposedHelpers.callStaticMethod(XposedHelpers.findClass("android.os.ServiceManager",loader),"getService","phone");
  if(handle==null)throw new IllegalStateException("phone 服务不可用");
  Class<?> stub=XposedHelpers.findClass(api.getName()+"$Stub",loader);
  service=XposedHelpers.callStaticMethod(stub,"asInterface",new Class<?>[]{IBinder.class},handle);
  if(service==null)throw new IllegalStateException("ITelephony 接口不可用");
  telephonyService=service;return service;
 }
 private static Object telephonyCall(String name,Object... args)throws Throwable{
  Class<?>[] types=new Class<?>[args.length];
  for(int i=0;i<args.length;i++)types[i]=args[i] instanceof Integer?int.class:args[i] instanceof Boolean?boolean.class:String.class;
  try(PhoneCallScope.Token ignored=internal.enter()){
   return XposedHelpers.callMethod(telephonyApi(),name,types,args);
  }
 }
 private static int subscriptionId(int slot){
  if(context==null||slot<0||slot>1)return -1;
  SubscriptionInfo info=context.getSystemService(SubscriptionManager.class).getActiveSubscriptionInfoForSimSlotIndex(slot);
  return info==null?-1:info.getSubscriptionId();
 }
 private static int slotForSubscriptionId(int subId){
  if(subId<0)return -1;
  if(subId0==subId)return 0;if(subId1==subId)return 1;
  return -1;
 }
 private static void updateSubscriptionIds(List<SubscriptionInfo> subs){int first=-1,second=-1;if(subs!=null)for(SubscriptionInfo info:subs){if(info.getSimSlotIndex()==0)first=info.getSubscriptionId();else if(info.getSimSlotIndex()==1)second=info.getSubscriptionId();}subId0=first;subId1=second;}
 private static boolean pendingBlocks(Bundle b,int slot){return b.getInt(Contract.k(slot,"protection"),2)!=Policy.OFF&&(pendingData&b.getInt(Contract.k(slot,"sources"),1<<(1-slot)))!=0;}
 static boolean active(){return config.getBoolean("enabled",false);}
 static boolean powerOff(Object tracker){try{Object p=XposedHelpers.getObjectField(tracker,"mPhone");Context c=context==null?(Context)XposedHelpers.callMethod(p,"getContext"):context;int s=(Integer)XposedHelpers.callMethod(p,"getPhoneId");return Settings.Global.getInt(c.getContentResolver(),"simcontrol_enabled",0)==1&&(Settings.Global.getInt(c.getContentResolver(),"simcontrol_radio_mask",3)&(1<<s))==0;}catch(Throwable e){return false;}}
 static synchronized void start(Context c,ClassLoader l){
  if(started)return;started=true;context=c.getApplicationContext()==null?c:c.getApplicationContext();loader=l;
  // Persistent radio markers apply before provider discovery; WFC stays gated until fresh preparation.
  config.putBoolean("enabled",Settings.Global.getInt(c.getContentResolver(),"simcontrol_enabled",0)==1);
  try{ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);NetworkRequest req=new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build();
   cm.registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),new ConnectivityManager.NetworkCallback(){
    @Override public void onAvailable(Network n){observeWifi();}
   });
   cm.registerNetworkCallback(req,new ConnectivityManager.NetworkCallback(){
    @Override public void onAvailable(Network n){monitor.execute(PhoneRuntime::tick);}
    @Override public void onLost(Network n){controls.execute(()->protectWifiLoss(n.getNetworkHandle()));monitor.execute(PhoneRuntime::tick);}
   });
  }catch(Throwable e){log("Network monitor: "+e);}
  monitor.scheduleWithFixedDelay(PhoneRuntime::tick,0,1,TimeUnit.SECONDS);
 }
 static String identity(String iccid,String salt)throws Exception{if(iccid==null||iccid.isEmpty())return "";Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(salt.getBytes("UTF-8"),"HmacSHA256"));StringBuilder h=new StringBuilder();for(byte x:mac.doFinal(iccid.getBytes("UTF-8")))h.append(String.format("%02x",x&255));return h.toString();}
 private static void tick(){try{
  Bundle before=Contract.call(context,"snapshot",null);config=before;Bundle b=new Bundle();b.putString("role","phone");b.putInt("phonePid",android.os.Process.myPid());b.putLong("phoneTime",SystemClock.elapsedRealtime());b.putString("phoneBuild",BUILD);b.putBoolean("radioReady",true);b.putBoolean("gateReady",true);b.putBoolean("wifiReconnectReady",true);b.putBoolean("netCountryReady",true);
  SubscriptionManager sm=context.getSystemService(SubscriptionManager.class);TelephonyManager tm=context.getSystemService(TelephonyManager.class);List<SubscriptionInfo> subs=sm.getActiveSubscriptionInfoList();updateSubscriptionIds(subs);
  observeWifi();
  for(int s=0;s<2;s++){
   String k=Contract.k(s,"");SubscriptionInfo found=null;if(subs!=null)for(SubscriptionInfo i:subs)if(i.getSimSlotIndex()==s){if(found!=null)throw new IllegalStateException("重复卡槽映射");found=i;}
   if(Contract.VENUS&&s==0){
    b.putBoolean("venusApproved",approved(0));
    b.putBoolean("venusIdle",tm.getCallState()==TelephonyManager.CALL_STATE_IDLE);
   }
   b.putInt(k+"subId",found==null?-1:found.getSubscriptionId());if(found!=null||tm.getSimState(s)==TelephonyManager.SIM_STATE_ABSENT)b.putString(k+"identity",found==null?"":identity(found.getIccId(),before.getString("salt","")));b.putString(k+"simName",found==null?"未插卡":found.getDisplayName()==null||found.getDisplayName().toString().trim().isEmpty()?"SIM "+(s+1):found.getDisplayName().toString());b.putString(k+"operator",found==null?"未插卡":found.getCarrierName().toString());b.putString(k+"simCountry",found==null?"":CountryPolicy.select("",found.getCountryIso(),tm.createForSubscriptionId(found.getSubscriptionId()).getSimCountryIso()));b.putInt(k+"simState",tm.getSimState(s));
   Object p=phone(s);if(p==null)continue;int subId=found==null?-1:found.getSubscriptionId();if(!venus14())p.getClass().getMethod("setRadioPower",boolean.class,boolean.class,boolean.class,boolean.class);b.putBoolean(k+"data",venus14()?subId>=0&&(Boolean)telephonyCall("isUserDataEnabled",subId):(Boolean)XposedHelpers.callMethod(XposedHelpers.callMethod(p,"getDataEnabledSettings"),"isUserDataEnabled"));b.putString(k+"wwan",String.valueOf(XposedHelpers.callMethod(p,"getServiceState")));b.putInt(k+"radio",binderInt(213,s,true));PhoneStatus.collect(b,k,p,tm.createForSubscriptionId(subId),b.getInt(k+"radio",-1));b.putString(k+"localeCountry",rawLocaleCountry(p));
   try(PhoneCallScope.Token ignored=internal.enter()){b.putBoolean(k+"wfcUser",venus14()?subId>=0&&(Boolean)telephonyCall("isVoWiFiSettingEnabled",subId):(Boolean)XposedHelpers.callMethod(ims(s),"isWfcEnabledByUser"));}
   b.putBoolean(k+"wfcAvailable",(Boolean)XposedHelpers.callMethod(p,"isWifiCallingEnabled"));b.putBoolean(k+"imsRegistered",(Boolean)XposedHelpers.callMethod(p,"isImsRegistered"));
   try{Object ip=XposedHelpers.callMethod(p,"getImsPhone");b.putString(k+"imsCapabilities",String.valueOf(XposedHelpers.getObjectField(XposedHelpers.callMethod(ip,"getCallTracker"),"mMmTelCapabilities")));}catch(Throwable ignored){b.putString(k+"imsCapabilities","未读取");}
  }
  ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);boolean wifi=false,vpn=false;String ssid="";long net=0;for(Network n:cm.getAllNetworks()){NetworkCapabilities caps=cm.getNetworkCapabilities(n);if(caps==null)continue;if(caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))vpn=true;if(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)){wifi=true;net=n.getNetworkHandle();}}
  if(wifi)try{ssid=Policy.ssid(context.getSystemService(WifiManager.class).getConnectionInfo().getSSID());}catch(Throwable ignored){}
  boolean globalsChanged=syncNetCountryGlobals(before,b);for(int s=0;s<2;s++)try{b.putString(Contract.k(s,"netCountryActual"),nz((String)XposedHelpers.callMethod(tm,"getNetworkCountryIso",s)));}catch(Throwable ignored){b.putString(Contract.k(s,"netCountryActual"),"");}String defNet=nz(tm.getNetworkCountryIso());if(!detectorBootRefreshed||globalsChanged||!defNet.equals(lastDefaultNetIso)){detectorBootRefreshed=true;lastDefaultNetIso=defNet;refreshCountryDetector();}b.putString("defaultNetCountry",defNet);b.putString("detectorCountry",lastDetectorCountry);
  b.putBoolean("airplane",Settings.Global.getInt(context.getContentResolver(),"airplane_mode_on",0)==1);b.putBoolean("wifiEnabled",context.getSystemService(WifiManager.class).isWifiEnabled());b.putBoolean("wifi",wifi);b.putString("ssid",ssid);b.putLong("networkId",net);b.putBoolean("vpn",vpn);b.putInt("defaultData",SubscriptionManager.getDefaultDataSubscriptionId());config=Contract.call(context,"report",b);
  for(int s=0;s<2;s++)if(approved(s)&&(!approvedIdentity[s].equals(config.getString(Contract.k(s,"identity"),""))||approvedHal[s]!=config.getLong(Contract.k(s,"imsHalEpoch"),-1)||config.getBoolean("override")||!config.getBoolean(Contract.k(s,"wfc")))){final int slot=s;deny(s);urgent.execute(()->{try{resetWfcGate(slot);}catch(Exception e){log("Gate reset: "+e);}});}
  if(active()){
   if(Contract.VENUS&&!config.getBoolean("override")&&Settings.Global.getInt(context.getContentResolver(),"simcontrol_wifi_only_airplane",0)==1){
    int allowed=Policy.exclusiveRadio(Contract.mask(config,"cell"),Contract.mask(config,"wfc"));
    if((activeSlots(config)&allowed)!=0){
     Settings.Global.putInt(context.getContentResolver(),"simcontrol_radio_mask",allowed);
     setPlanAirplane(false,false);
    }
   }
   int mask=0;for(int s=0;s<2;s++)if(Contract.blocked(config,s)&&(config.getBoolean(Contract.k(s,"wfcUser"))||approved(s)))mask|=1<<s;if(mask!=0){final int targets=mask;controls.execute(()->protectCurrent(targets));}
   if(!config.getBoolean("override"))for(int s=0;s<2;s++)if(config.getBoolean(Contract.k(s,"intent"))&&Contract.bound(config,s)&&!approved(s)&&!Contract.blocked(config,s)&&wifi){Contract.call(context,"wake",null);break;}
  }
  Bundle q=new Bundle();q.putString("role","phone");Bundle cmd=Contract.call(context,"poll",q);if(cmd.containsKey("op")){if(cmd.getString("op").equals("airplane"))urgent.execute(()->execute(cmd));else if(cmd.getString("op").equals("wifiReconnect"))wifiControls.execute(()->execute(cmd));else controls.execute(()->execute(cmd));}
 }catch(Throwable e){int old=approvals.getAndSet(0);for(int s=0;s<2;s++)if((old&(1<<s))!=0){final int slot=s;urgent.execute(()->{try{resetWfcGate(slot);}catch(Exception ignored){}});}log("Phone poll: "+e);}}
 // Observe an associated Wi-Fi network, including local networks without Internet validation.
 private static long connectedWifi(){
  if(context==null||!context.getSystemService(WifiManager.class).isWifiEnabled())return 0;
  ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
  for(Network n:cm.getAllNetworks()){NetworkCapabilities caps=cm.getNetworkCapabilities(n);if(caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))return n.getNetworkHandle();}return 0;
 }
 private static void observeWifi(){try{
  if(context==null||!active())return;final long ticket;
  synchronized(dataLock){ticket=networkSwitch.wifi(connectedWifi());if(ticket==0)return;for(int s=0;s<2;s++)dataGeneration[s]++;pendingData=0;}
  controls.execute(()->{try{for(int s=0;s<2;s++){final int slot=s;if(venus14()){synchronized(dataLock){if(!active()||!networkSwitch.current(ticket)||connectedWifi()==0)continue;int subId=subscriptionId(slot);if(subId>=0&&userDataEnabled(subId))setUserDataForSlot(slot,false);}}else onPhone(slot,()->{synchronized(dataLock){if(!active()||!networkSwitch.current(ticket)||connectedWifi()==0)return;Object ph=phone(slot);if(ph==null)return;Object settings=XposedHelpers.callMethod(ph,"getDataEnabledSettings");if((Boolean)XposedHelpers.callMethod(settings,"isUserDataEnabled"))XposedHelpers.callMethod(settings,"setUserDataEnabled",new Class<?>[]{boolean.class,boolean.class},false,false);}});}log("Wi-Fi connected: mobile data disabled");}catch(Throwable e){log("Wi-Fi/data switch: "+e);}finally{monitor.execute(PhoneRuntime::tick);}});
 }catch(Throwable e){log("Wi-Fi observation: "+e);}}
 static int binderInt(int tx,int id,boolean radio)throws Throwable{if(venus14())return modemRadio(id);IBinder binder=(IBinder)XposedHelpers.callStaticMethod(XposedHelpers.findClass("android.os.ServiceManager",loader),"getService","phone");Parcel a=Parcel.obtain(),r=Parcel.obtain();try{a.writeInterfaceToken("com.android.internal.telephony.ITelephony");a.writeInt(id);if(radio){a.writeString("com.android.phone");a.writeString("simcontrol");}if(!binder.transact(tx,a,r,0))throw new IllegalStateException();r.readException();return r.readInt();}finally{a.recycle();r.recycle();}}
 static void onPhone(int s,Runnable r)throws Exception{
  Object p=phone(s);if(p==null)throw new IllegalStateException("电话服务未就绪");
  Handler h=p instanceof Handler?(Handler)p:main;
  CountDownLatch latch=new CountDownLatch(1);final Throwable[] error={null};
  java.util.concurrent.atomic.AtomicBoolean pending=new java.util.concurrent.atomic.AtomicBoolean(true);
  h.post(()->{
   try(PhoneCallScope.Token ignored=internal.enter()){if(pending.getAndSet(false))r.run();}
   catch(Throwable e){error[0]=e;}finally{latch.countDown();}
  });
  if(!latch.await(10,TimeUnit.SECONDS)){pending.set(false);throw new IllegalStateException("电话线程响应超时");}
  if(error[0]!=null)throw new IllegalStateException(error[0]);
 }
 private static boolean userDataEnabled(int subId){try{return Boolean.TRUE.equals(telephonyCall("isUserDataEnabled",subId));}catch(Throwable e){throw new IllegalStateException(e);}}
 private static void setUserDataForSlot(int s,boolean on){if(venus14()){int subId=subscriptionId(s);if(subId<0)return;try{telephonyCall("setDataEnabledForReason",subId,0,on,"com.android.phone");}catch(Throwable e){throw new IllegalStateException(e);}}else{Object p=phone(s),settings=XposedHelpers.callMethod(p,"getDataEnabledSettings");XposedHelpers.callMethod(settings,"setUserDataEnabled",new Class<?>[]{boolean.class,boolean.class},on,false);}}
 private static void setWfcDirect(int s,boolean on){if(venus14()){int subId=subscriptionId(s);if(subId<0){if(on)throw new IllegalStateException("SIM 服务未就绪");return;}try{telephonyCall("setVoWiFiSettingEnabled",subId,on);}catch(Throwable e){throw new IllegalStateException(e);}}else XposedHelpers.callMethod(ims(s),"setWfcSetting",on);}
 static void setWfc(int s,boolean on)throws Exception{if(venus14()){setWfcDirect(s,on);return;}onPhone(s,()->setWfcDirect(s,on));}
 private static void resetWfcGate(int s)throws Exception{if(venus14()){if(subscriptionId(s)<0)return;try{XposedHelpers.callMethod(ims(s),"setWfcNonPersistent",false,1);return;}catch(Throwable ignored){setWfcDirect(s,false);return;}}onPhone(s,()->XposedHelpers.callMethod(ims(s),"setWfcNonPersistent",false,1));}
 private static void radioPower(Object p,int s,boolean on){
  if(venus14()){int subId=subscriptionId(s);if(subId<0)return;try{if(!Boolean.TRUE.equals(telephonyCall("setRadioForSubscriber",subId,on)))throw new IllegalStateException("系统拒绝切换蜂窝");}catch(Throwable e){throw new IllegalStateException(e);}return;}
  XposedHelpers.callMethod(p,"setRadioPower",new Class<?>[]{boolean.class,boolean.class,boolean.class,boolean.class},on,false,false,true);
 }
 private static void setRadio(int s,boolean on)throws Exception{if(venus14()){radioPower(phone(s),s,on);return;}onPhone(s,()->radioPower(phone(s),s,on));}
 static void protect(int mask,String reason){protect(mask,reason,0,0);}
 private static void protect(int mask,String reason,int cause,long lostNetwork){try{
  Bundle current=Contract.call(context,"snapshot",null);if(!current.getBoolean("enabled"))return;
  Bundle request=new Bundle();request.putInt("mask",mask);request.putString("reason",reason);request.putInt("cause",cause);request.putLong("lostNetwork",lostNetwork);
  config=Contract.call(context,"guard",request);int applied=config.getInt("guardAppliedMask",0);
  for(int slot=0;slot<2;slot++)if((applied&(1<<slot))!=0){deny(slot);setWfc(slot,false);}
 }catch(Throwable e){log("Protect failed: "+e);}}
 private static void protectCurrent(int mask){protect(mask,"保护条件已触发",1,0);}
 private static void protectWifiLoss(long lostNetwork){protect(3,"Wi-Fi 已断开",2,lostNetwork);}
 private static void checkReconnect(Bundle cmd,int slot,long hal,int imsPid)throws Exception{
  checkReconnect(cmd,slot,hal,imsPid,true);
 }
 private static void checkReconnect(Bundle cmd,int slot,long hal,int imsPid,boolean requireWifi)throws Exception{
  Bundle b=Contract.call(context,"snapshot",null);String k=Contract.k(slot,"");
  if(cmd.getLong("epoch")!=b.getLong("epoch")||b.getBoolean("override")||!b.getBoolean("enabled")||!Contract.bound(b,slot)||!cmd.getString("identity","").equals(b.getString(k+"identity",""))||!b.getBoolean(k+"intent")||!b.getBoolean(k+"wfc")||b.getInt("imsPid",-1)!=imsPid||b.getLong(k+"imsHalEpoch",-1)!=hal||SystemClock.elapsedRealtime()-b.getLong("phoneTime",0)>5000)throw new IllegalStateException("Wi-Fi 重连已取消");
  if(requireWifi){
   if(!context.getSystemService(WifiManager.class).isWifiEnabled())throw new IllegalStateException("Wi-Fi 已关闭");
  }else if(!Contract.reconnecting(b)||cmd.getLong("nonce")!=b.getLong("wifiReconnectToken",-1)||!b.getBoolean("airplane")||b.getInt("s0.radio",-1)!=0||b.getInt("s1.subId",-1)>=0){
   throw new IllegalStateException("飞行模式重连条件已变化");
  }
  for(int index=0;index<2;index++)if(b.getBoolean(Contract.k(index,"wfcUser"))||approved(index)){
   synchronized(dataLock){if(pendingBlocks(b,index)||Policy.blocks(b.getInt(Contract.k(index,"protection"),2),b.getInt(Contract.k(index,"sources"),1<<(1-index)),Contract.dataMask(b),true))throw new IllegalStateException("数据保护条件已触发，停止重连");}
  }
 }
 private static void reconnectWifi(Bundle cmd,int slot)throws Exception{
  if(slot<0||slot>1)throw new IllegalArgumentException("slot");
  Bundle initial=Contract.call(context,"snapshot",null);long hal=initial.getLong(Contract.k(slot,"imsHalEpoch"),-1);int imsPid=initial.getInt("imsPid",-1);
  checkReconnect(cmd,slot,hal,imsPid);WifiManager wifi=context.getSystemService(WifiManager.class);android.net.wifi.WifiInfo info=wifi.getConnectionInfo();int savedId=info.getNetworkId();long oldNetwork=initial.getLong("networkId");
  if(savedId<0||oldNetwork==0||!initial.getBoolean("wifi"))throw new IllegalStateException("请先连接 Wi-Fi");
  boolean cycle=Contract.VENUS&&slot==0&&initial.getBoolean("airplane")
      &&initial.getInt("s0.radio",-1)==0&&initial.getInt("s1.subId",-1)<0;
  java.lang.reflect.Method connect=WifiManager.class.getDeclaredMethod("connect",int.class,Class.forName("android.net.wifi.WifiManager$ActionListener"));connect.setAccessible(true);
  final long[] leaseUntil={0};Bundle lease=new Bundle();lease.putInt("slot",slot);lease.putLong("expectedEpoch",cmd.getLong("epoch"));lease.putString("identity",cmd.getString("identity",""));lease.putLong("token",cmd.getLong("nonce"));
  lease.putBoolean("temporaryDns",cycle&&cmd.getBoolean("temporaryDns"));
  try{
   synchronized(dataLock){checkReconnect(cmd,slot,hal,imsPid);config=Contract.call(context,"wifiReconnectBegin",lease);leaseUntil[0]=config.getLong("wifiReconnectUntil");}
   long end=SystemClock.elapsedRealtime()+6000;boolean disconnected=false;
   if(cycle){
    if(!wifi.setWifiEnabled(false))throw new IllegalStateException("系统拒绝关闭 Wi-Fi");
    try(AutoCloseable restore=()->{
     if(!wifi.setWifiEnabled(true))throw new IllegalStateException("请重新打开 Wi-Fi");
    }){
     while(SystemClock.elapsedRealtime()<end){
      checkReconnect(cmd,slot,hal,imsPid,false);
      if(wifi.getWifiState()==WifiManager.WIFI_STATE_DISABLED&&connectedWifi()==0){
       disconnected=true;
       break;
      }
      Thread.sleep(150);
     }
    }
    while(!wifi.isWifiEnabled()&&SystemClock.elapsedRealtime()<leaseUntil[0]-8000){
     checkReconnect(cmd,slot,hal,imsPid,false);Thread.sleep(200);
    }
    log("Venus airplane Wi-Fi cycle disabled="+disconnected+" enabled="+wifi.isWifiEnabled());
   }else{
    if(!wifi.disconnect())throw new IllegalStateException("Wi-Fi 断开请求失败");
    while(SystemClock.elapsedRealtime()<end){checkReconnect(cmd,slot,hal,imsPid);Bundle b=Contract.call(context,"snapshot",null);if(!b.getBoolean("wifi")){disconnected=true;break;}Thread.sleep(200);}
   }
   checkReconnect(cmd,slot,hal,imsPid);
   // Attempt to restore the original network even if the disconnection observation timed out.
   synchronized(dataLock){checkReconnect(cmd,slot,hal,imsPid);connect.invoke(wifi,savedId,null);}
   if(!disconnected)throw new IllegalStateException("未确认 Wi-Fi 已断开，请查询状态");
   end=leaseUntil[0]-1000;boolean connected=false;
   while(SystemClock.elapsedRealtime()<end){checkReconnect(cmd,slot,hal,imsPid);Bundle b=Contract.call(context,"snapshot",null);if(b.getBoolean("wifi")){
    if(WifiReconnectPolicy.reconnected(oldNetwork,b.getLong("networkId"),connectedWifi(),
       savedId,wifi.getConnectionInfo().getNetworkId())){connected=true;break;}
   }Thread.sleep(250);}
   if(!connected)throw new IllegalStateException("Wi-Fi 重连超时");
   lease.putBoolean("connected",true);
   log("Wi-Fi reconnect completed; normal protection resumed");
  }finally{try{config=Contract.call(context,"wifiReconnectEnd",lease);}finally{monitor.execute(PhoneRuntime::tick);}}
 }
 private static int activeSlots(Bundle state){
  int mask=0;
  for(int s=0;s<2;s++)if(state.getInt(Contract.k(s,"subId"),-1)>=0)mask|=1<<s;
  return mask;
 }
 private static void setPlanAirplane(boolean on,boolean wifiOnly){
  boolean wasOn=Settings.Global.getInt(context.getContentResolver(),"airplane_mode_on",0)==1;
  if(wasOn!=on)XposedHelpers.callMethod(context.getSystemService(ConnectivityManager.class),"setAirplaneMode",on);
  Settings.Global.putInt(context.getContentResolver(),"simcontrol_wifi_only_airplane",wifiOnly?1:0);
  if(wifiOnly){
   WifiManager wifi=context.getSystemService(WifiManager.class);
   if(!wifi.isWifiEnabled())wifi.setWifiEnabled(true);
   if(!wasOn)for(int delay:new int[]{750,2000,4000})main.postDelayed(()->{
    try{
     if(Settings.Global.getInt(context.getContentResolver(),"simcontrol_wifi_only_airplane",0)==1
        &&Settings.Global.getInt(context.getContentResolver(),"airplane_mode_on",0)==1
        &&!Contract.reconnecting(Contract.call(context,"snapshot",null))
        &&wifi.getWifiState()==WifiManager.WIFI_STATE_DISABLED)wifi.setWifiEnabled(true);
    }catch(Throwable e){log("Wi-Fi after airplane transition: "+e);}
   },delay);
  }
 }
 private static void execute(Bundle cmd){Bundle result=new Bundle();result.putLong("nonce",cmd.getLong("nonce"));try{
  config=Contract.call(context,"snapshot",null);String op=cmd.getString("op","");int s=cmd.getInt("slot",-1);if(!op.equals("airplane")&&cmd.getLong("epoch")!=config.getLong("epoch"))throw new IllegalStateException("请求已取消");
  if(op.equals("airplane")){approvals.set(0);Settings.Global.putInt(context.getContentResolver(),"simcontrol_enabled",1);Settings.Global.putInt(context.getContentResolver(),"simcontrol_radio_mask",0);StringBuilder error=new StringBuilder();for(int i=0;i<2;i++)try{setWfc(i,false);}catch(Exception e){error.append("卡 ").append(i+1).append(" WFC 关闭失败；");}setPlanAirplane(true,false);if(error.length()>0)throw new IllegalStateException(error.toString());}
  else if(op.equals("wifiOnly")&&Contract.VENUS){
   if(s<0||s>1||!Contract.bound(config,s)||!config.getBoolean(Contract.k(s,"intent"))
     ||!config.getBoolean(Contract.k(s,"wfc"))||config.getBoolean("override")
     ||!cmd.getString("identity","").equals(config.getString(Contract.k(s,"identity"),"")))
      throw new IllegalStateException("SIM 或方案已更改");
   int mask=Settings.Global.getInt(context.getContentResolver(),"simcontrol_radio_mask",3)&~(1<<s);
   Settings.Global.putInt(context.getContentResolver(),"simcontrol_radio_mask",mask);
   Settings.Global.putInt(context.getContentResolver(),"simcontrol_enabled",1);
   if(Policy.wifiOnlyAirplane(activeSlots(config),Contract.mask(config,"cell"),Contract.mask(config,"wfc")))
    setPlanAirplane(true,true);
   if(binderInt(213,s,true)!=0)setRadio(s,false);
  }
  else if(op.equals("wifiReconnect")){reconnectWifi(cmd,s);}
  else if(op.equals("radio")){
   final long ticket=cmd.getLong("epoch");final int mask=cmd.getInt("mask")&3;
   Runnable applyRadio=()->{Bundle live=Contract.call(context,"snapshot",null);if(live.getLong("epoch")!=ticket||live.getBoolean("override"))throw new IllegalStateException("请求已取消");
    Settings.Global.putInt(context.getContentResolver(),"simcontrol_enabled",1);Settings.Global.putInt(context.getContentResolver(),"simcontrol_radio_mask",mask);
    if(Contract.VENUS){
     boolean allWifi=Policy.wifiOnlyAirplane(activeSlots(live),mask,Contract.mask(live,"wfc"));
     setPlanAirplane(allWifi||cmd.getBoolean("airplane"),allWifi);
    }else XposedHelpers.callMethod(context.getSystemService(ConnectivityManager.class),"setAirplaneMode",cmd.getBoolean("airplane"));
    int wifi=cmd.getInt("wifi",-1);if(wifi!=-1&&!context.getSystemService(WifiManager.class).setWifiEnabled(wifi==1))throw new IllegalStateException("Wi-Fi 开关未完成");
    for(int i=0;i<2;i++){live=Contract.call(context,"snapshot",null);if(live.getLong("epoch")!=ticket)break;Object p=phone(i);if(p!=null)radioPower(p,i,(mask&(1<<i))!=0);}
    live=Contract.call(context,"snapshot",null);if(live.getLong("epoch")!=ticket){if(live.getBoolean("override")){Settings.Global.putInt(context.getContentResolver(),"simcontrol_radio_mask",0);XposedHelpers.callMethod(context.getSystemService(ConnectivityManager.class),"setAirplaneMode",true);}throw new IllegalStateException("请求已取消");}
   };
   if(venus14())applyRadio.run();else onPhone(0,applyRadio);
  }
  else if(op.equals("wfc")){
   if(s<0||s>1)throw new IllegalArgumentException();boolean on=cmd.getBoolean("on");
   if(on){
    if(Contract.VENUS&&binderInt(213,s,true)!=0)throw new IllegalStateException("请先关闭本卡蜂窝搜索");
    Bundle fresh=Contract.call(context,"snapshot",null);
    if(!fresh.getBoolean(Contract.k(s,"wfc"))||fresh.getBoolean("override")||!Contract.bound(fresh,s)||Contract.blocked(fresh,s)||!fresh.getBoolean("wifi")||!cmd.getString("identity","").equals(fresh.getString(Contract.k(s,"identity"),"")))throw new IllegalStateException("开启条件已改变");
    synchronized(dataLock){if(pendingBlocks(fresh,s))throw new IllegalStateException("移动数据正在开启");}
    try{
     final long ticket=cmd.getLong("epoch");final int slot=s;
     Runnable enableWfc=()->{Bundle live=Contract.call(context,"snapshot",null);synchronized(dataLock){if(pendingBlocks(live,slot)||live.getLong("epoch")!=ticket||live.getBoolean("override")||Contract.blocked(live,slot)||!live.getBoolean("wifi")||!Contract.bound(live,slot))throw new IllegalStateException("开启请求已取消");approvedHal[slot]=live.getLong(Contract.k(slot,"imsHalEpoch"),-1);approvedIdentity[slot]=live.getString(Contract.k(slot,"identity"),"");approve(slot);setWfcDirect(slot,true);}};
     if(venus14())enableWfc.run();else onPhone(s,enableWfc);
    }catch(Exception e){deny(s);throw e;}
   }else{deny(s);setWfc(s,false);}
  }
  else if(op.equals("syncCountry")){detectorBootRefreshed=false;tick();}
  else throw new IllegalArgumentException("Unknown phone operation");result.putBoolean("ok",true);
 }catch(Throwable e){result.putBoolean("ok",false);result.putString("error",e.getMessage());}Contract.call(context,"reply",result);monitor.execute(PhoneRuntime::tick);}
 static void installData(ClassLoader l)throws Throwable{
  loader=l;
  if(venus14()){
   Class<?> pim=XposedHelpers.findClass("com.android.phone.PhoneInterfaceManager",l);
   // PhoneInterfaceManager has already checked Binder permissions and package ownership here.
   Class<?> settings=XposedHelpers.findClass("com.android.internal.telephony.data.DataSettingsManager",l);
   XposedHelpers.findAndHookMethod(settings,"setDataEnabled",int.class,boolean.class,String.class,new XC_MethodHook(){@Override protected void beforeHookedMethod(MethodHookParam p)throws Throwable{
    if(internalPhoneCall()||(Integer)p.args[0]!=TelephonyManager.DATA_ENABLED_REASON_USER)return;
    Object ph=XposedHelpers.getObjectField(p.thisObject,"mPhone");
    beforeDataChange(p,(Integer)XposedHelpers.callMethod(ph,"getPhoneId"),(Boolean)p.args[1]);
   }});
   installAndroid14WfcGates(pim);
  }else{
   Class<?> type=XposedHelpers.findClass("com.android.internal.telephony.dataconnection.DataEnabledSettings",l);
   XposedHelpers.findAndHookMethod(type,"setUserDataEnabled",boolean.class,boolean.class,new XC_MethodHook(){@Override protected void beforeHookedMethod(MethodHookParam p)throws Throwable{
    Object ph=XposedHelpers.getObjectField(p.thisObject,"mPhone");int source=(Integer)XposedHelpers.callMethod(ph,"getPhoneId");beforeDataChange(p,source,(Boolean)p.args[0]);
   }});
  }
  try{installImsManagerGates(l);}catch(Throwable e){if(!venus14())throw e;log("Android 14 ImsManager hooks: "+e);}
 }
 private static void beforeDataChange(XC_MethodHook.MethodHookParam p,int source,boolean on)throws Throwable{
  if(internalPhoneCall()||context==null||!active()||source<0||source>1)return;
  final long generation;
  synchronized(dataLock){
   generation=++dataGeneration[source];
   if(!on){pendingData&=~(1<<source);return;}
   networkSwitch.data();WifiManager wifi=context.getSystemService(WifiManager.class);
   if(wifi.isWifiEnabled()&&!wifi.setWifiEnabled(false)){p.setResult(null);log("Mobile data cancelled: Wi-Fi disable request failed");return;}
  }
  int targets=0;Bundle b=config;
  for(int s=0;s<2;s++)if(b.getInt(Contract.k(s,"protection"),2)!=0&&(b.getInt(Contract.k(s,"sources"),1<<(1-s))&(1<<source))!=0&&b.getBoolean(Contract.k(s,"wfc")))targets|=1<<s;
  if(targets==0)return;
  synchronized(dataLock){pendingData|=1<<source;}
  p.setResult(null);final int mask=targets;Member original=p.method;Object receiver=p.thisObject;Object[] args=p.args.clone();
  controls.execute(()->{try{
   synchronized(dataLock){if(dataGeneration[source]!=generation)return;}
   protect(mask,"卡 "+(source+1)+" 数据开启，VoWiFi 已关闭");long end=SystemClock.elapsedRealtime()+25000;boolean off=false;
   while(SystemClock.elapsedRealtime()<end){
    synchronized(dataLock){if(dataGeneration[source]!=generation)return;}
    off=true;for(int s=0;s<2;s++)if((mask&(1<<s))!=0){try(PhoneCallScope.Token ignored=internal.enter()){if(wfcEnabledByUser(s)||(Boolean)XposedHelpers.callMethod(phone(s),"isWifiCallingEnabled"))off=false;}}
    if(off)break;Thread.sleep(250);
   }
   if(!off)throw new IllegalStateException("VoWiFi 尚未关闭，数据请求未执行");
   onPhone(source,()->{synchronized(dataLock){if(dataGeneration[source]!=generation)return;try{XposedBridge.invokeOriginalMethod(original,receiver,args);}catch(Throwable e){throw new RuntimeException(e);}}});
  }catch(Throwable e){log("Data guard: "+e);}finally{synchronized(dataLock){if(dataGeneration[source]==generation)pendingData&=~(1<<source);}monitor.execute(PhoneRuntime::tick);}});
 }
 private static boolean wfcEnabledByUser(int s)throws Throwable{
  if(venus14()){int subId=subscriptionId(s);return subId>=0&&(Boolean)telephonyCall("isVoWiFiSettingEnabled",subId);}
  return (Boolean)XposedHelpers.callMethod(ims(s),"isWfcEnabledByUser");
 }
 private static void installAndroid14WfcGates(Class<?> pim){
  XposedBridge.hookAllMethods(pim,"isVoWiFiSettingEnabled",new XC_MethodHook(){@Override protected void afterHookedMethod(MethodHookParam p)throws Throwable{
   if(internalPhoneCall()||p.hasThrowable()||p.args==null||p.args.length<1||!(p.args[0] instanceof Integer))return;
   if(context==null||(!active()&&Settings.Global.getInt(context.getContentResolver(),"simcontrol_enabled",0)!=1))return;
   int s=slotForSubscriptionId((Integer)p.args[0]);if(s>=0&&(!approved(s)||config.getBoolean("override")||!config.getBoolean(Contract.k(s,"wfc"))))p.setResult(false);
  }});
  XposedBridge.hookAllMethods(pim,"setVoWiFiSettingEnabled",new XC_MethodHook(){@Override protected void beforeHookedMethod(MethodHookParam p)throws Throwable{
   if(internalPhoneCall()||context==null||!active()||p.args==null||p.args.length<2||!(p.args[0] instanceof Integer)||!(p.args[1] instanceof Boolean))return;
   int s=slotForSubscriptionId((Integer)p.args[0]);if(s<0)return;
   Bundle event=new Bundle();event.putInt("slot",s);boolean on=(Boolean)p.args[1];event.putBoolean("close",!on);deny(s);if(on)p.setResult(null);
   controls.execute(()->{try{Contract.call(context,"external",event);}catch(Throwable e){log("External WFC: "+e);}});
  }});
 }
 private static void installImsManagerGates(ClassLoader l)throws Throwable{
  Class<?> im=XposedHelpers.findClass("com.android.ims.ImsManager",l);
  XposedHelpers.findAndHookMethod(im,"setWfcNonPersistent",boolean.class,int.class,new XC_MethodHook(){
   @Override protected void beforeHookedMethod(MethodHookParam p)throws Throwable{
    if(internalPhoneCall()||!Boolean.TRUE.equals(p.args[0]))return;
    Context c=(Context)XposedHelpers.getObjectField(p.thisObject,"mContext");if(!active()&&Settings.Global.getInt(c.getContentResolver(),"simcontrol_enabled",0)!=1)return;
    int s=(Integer)XposedHelpers.getObjectField(p.thisObject,"mPhoneId");if(s>=0&&s<2&&!approved(s))p.args[0]=false;
   }
  });
  XposedBridge.hookAllMethods(im,"changeMmTelCapability",new XC_MethodHook(){
   @Override protected void beforeHookedMethod(MethodHookParam p)throws Throwable{
    if(internalPhoneCall())return;
    Context c=(Context)XposedHelpers.getObjectField(p.thisObject,"mContext");if(!active()&&Settings.Global.getInt(c.getContentResolver(),"simcontrol_enabled",0)!=1)return;
    int s=(Integer)XposedHelpers.getObjectField(p.thisObject,"mPhoneId");if(s<0||s>1||approved(s))return;
    if(p.args.length==3&&p.args[1] instanceof Integer&&((Integer)p.args[1])==1&&Boolean.TRUE.equals(p.args[2]))p.args[2]=false;
    else if(p.args.length==1&&p.args[0]!=null){
     Object original=p.args[0];Object replacement=XposedHelpers.newInstance(original.getClass());
     for(Object pair:(List<?>)XposedHelpers.callMethod(original,"getCapabilitiesToDisable"))XposedHelpers.callMethod(replacement,"addCapabilitiesToDisableForTech",XposedHelpers.callMethod(pair,"getCapability"),XposedHelpers.callMethod(pair,"getRadioTech"));
     for(Object pair:(List<?>)XposedHelpers.callMethod(original,"getCapabilitiesToEnable")){int capability=(Integer)XposedHelpers.callMethod(pair,"getCapability"),tech=(Integer)XposedHelpers.callMethod(pair,"getRadioTech");XposedHelpers.callMethod(replacement,tech==1?"addCapabilitiesToDisableForTech":"addCapabilitiesToEnableForTech",capability,tech);}
     p.args[0]=replacement;
    }
   }
  });
  XposedHelpers.findAndHookMethod(im,"isWfcEnabledByUser",new XC_MethodHook(){@Override protected void afterHookedMethod(MethodHookParam p)throws Throwable{if(internalPhoneCall())return;Context c=(Context)XposedHelpers.getObjectField(p.thisObject,"mContext");if(!active()&&Settings.Global.getInt(c.getContentResolver(),"simcontrol_enabled",0)!=1)return;int s=(Integer)XposedHelpers.getObjectField(p.thisObject,"mPhoneId");if(s>=0&&s<2&&(!approved(s)||config.getBoolean("override")||!config.getBoolean(Contract.k(s,"wfc"))))p.setResult(false);}});
  if(!venus14())XposedHelpers.findAndHookMethod(im,"setWfcSetting",boolean.class,new XC_MethodHook(){@Override protected void beforeHookedMethod(MethodHookParam p)throws Throwable{if(internalPhoneCall()||context==null||!active())return;int s=(Integer)XposedHelpers.getObjectField(p.thisObject,"mPhoneId");if(s<0||s>1)return;Bundle event=new Bundle();event.putInt("slot",s);boolean on=(Boolean)p.args[0];event.putBoolean("close",!on);deny(s);if(on)p.setResult(null);controls.execute(()->{try{Contract.call(context,"external",event);}catch(Throwable e){log("External WFC: "+e);}});}});
 }
 static void installCountry(ClassLoader l){
  loader=l;
  try{
   Class<?> pim=XposedHelpers.findClass("com.android.phone.PhoneInterfaceManager",l);
   XposedBridge.hookAllMethods(pim,"getNetworkCountryIsoForPhone",new XC_MethodHook(){
    @Override protected void beforeHookedMethod(MethodHookParam p){
     if(Boolean.TRUE.equals(inCountryHook.get())||p.args==null||p.args.length!=1||!(p.args[0] instanceof Integer))return;
     int s=(Integer)p.args[0];
     if(s<0||s>1)return;
     inCountryHook.set(true);
     try{
      String iso=networkCountryOverride(s,l);
      if(!iso.isEmpty())p.setResult(iso);
     }finally{inCountryHook.remove();}
    }
   });
  }catch(Throwable e){log("Country hook install: "+e);}
 }
 private static String networkCountryOverride(int s,ClassLoader l){
  try{
   Context c=context;
   if(c==null){Object ph=phone(s);if(ph!=null)c=(Context)XposedHelpers.callMethod(ph,"getContext");}
   if(c==null)return "";
   ContentResolver cr=c.getContentResolver();
   boolean enabled=Settings.Global.getInt(cr,"simcontrol_enabled",0)==1;
   boolean radioOff=(Settings.Global.getInt(cr,"simcontrol_radio_mask",3)&(1<<s))==0;
   boolean fix=Settings.Global.getInt(cr,"simcontrol_net_fix",1)==1;
   int mode=Settings.Global.getInt(cr,"simcontrol_net_mode_"+s,CountryPolicy.NET_MODE_AUTO);
   String cached=nz(Settings.Global.getString(cr,"simcontrol_net_iso_"+s));
   String netOverride="",vfcCountry="",simCountry="";
   Bundle cfg=config;
   if(cfg!=null&&!cfg.isEmpty()){
    if(cfg.containsKey("netCountryFix"))fix=cfg.getBoolean("netCountryFix",true);
    String k=Contract.k(s,"");
    if(cfg.containsKey(k+"netCountryMode"))mode=cfg.getInt(k+"netCountryMode",mode);
    netOverride=cfg.getString(k+"netCountry","");
    vfcCountry=cfg.getBoolean(k+"fixCountry",true)?cfg.getString(k+"country",""):"";
    simCountry=cfg.getString(k+"simCountry","");
   }
   String propSim=simCountry.isEmpty()?propSimCountry(s,l):"";
   return CountryPolicy.resolveNetworkCountry(fix,mode,enabled,radioOff,netOverride,vfcCountry,propSim.isEmpty()?simCountry:propSim,cached);
  }catch(Throwable e){return "";}
 }
 private static boolean syncNetCountryGlobals(Bundle before,Bundle reported){
  boolean changed=false;
  try{
   ContentResolver cr=context.getContentResolver();
   int fix=before.getBoolean("netCountryFix",true)?1:0;
   if(Settings.Global.getInt(cr,"simcontrol_net_fix",-1)!=fix){Settings.Global.putInt(cr,"simcontrol_net_fix",fix);changed=true;}
   for(int s=0;s<2;s++){
    String k=Contract.k(s,"");
    int mode=before.getInt(k+"netCountryMode",CountryPolicy.NET_MODE_AUTO);
    if(Settings.Global.getInt(cr,"simcontrol_net_mode_"+s,-1)!=mode){Settings.Global.putInt(cr,"simcontrol_net_mode_"+s,mode);changed=true;}
    String cached=nz(Settings.Global.getString(cr,"simcontrol_net_iso_"+s));
    String vfc=before.getBoolean(k+"fixCountry",true)?before.getString(k+"country",""):"";
    String sim=reported.getString(k+"simCountry","");
    if(sim.isEmpty())sim=propSimCountry(s,loader);
    String target=CountryPolicy.targetNetworkIso(before.getString(k+"netCountry",""),vfc,sim,cached);
    reported.putString(k+"netCountryTarget",target);
    if(!target.equals(cached)){Settings.Global.putString(cr,"simcontrol_net_iso_"+s,target);changed=true;}
   }
  }catch(Throwable e){log("Sync country globals: "+e);}
  return changed;
 }
 private static void refreshCountryDetector(){
  try{
   Object cd=context.getSystemService("country_detector");
   if(cd==null){lastDetectorCountry="服务不可用";return;}
   Object c=XposedHelpers.callMethod(cd,"detectCountry");
   if(c==null){lastDetectorCountry="无结果";return;}
   String iso=nz((String)XposedHelpers.callMethod(c,"getCountryIso"));
   int src=(Integer)XposedHelpers.callMethod(c,"getSource");
   lastDetectorCountry=(iso.isEmpty()?"空":iso)+" ("+sourceName(src)+")";
  }catch(Throwable e){lastDetectorCountry="读取失败";}
 }
 private static String rawLocaleCountry(Object p){
  try{
   Object sst=XposedHelpers.callMethod(p,"getServiceStateTracker");
   if(sst==null)return "";
   Object lt=XposedHelpers.callMethod(sst,"getLocaleTracker");
   return lt==null?"":nz((String)XposedHelpers.callMethod(lt,"getCurrentCountry"));
  }catch(Throwable e){return "";}
 }
 private static String propSimCountry(int s,ClassLoader l){
  try{
   String v=(String)XposedHelpers.callStaticMethod(XposedHelpers.findClass("android.os.SystemProperties",l),"get","gsm.sim.operator.iso-country","");
   if(v==null||v.isEmpty())return "";
   String[] parts=v.split(",",-1);
   return s<parts.length?nz(parts[s]):"";
  }catch(Throwable e){return "";}
 }
 private static String sourceName(int s){return s==0?"网络":s==1?"定位":s==2?"SIM":s==3?"系统语言":"未知("+s+")";}
 private static String nz(String v){return v==null?"":v.trim();}
}
