package io.github.wificalling.simcontrol;
import android.app.*;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;
public final class CoordinatorService extends Service {
 private final Handler handler=new Handler(Looper.getMainLooper());private final long[] retry={0,0};private final int[] attempts={0,0};private long network,stable,lastEpoch=-1;
 private final long[] completedHal={-1,-1};private final int[] completedPid={-1,-1};private final boolean[] failed={false,false};
 private final Runnable loop=new Runnable(){@Override public void run(){evaluate();handler.postDelayed(this,5000);}};
 @Override public void onCreate(){super.onCreate();NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("network","双卡网络",NotificationManager.IMPORTANCE_LOW));Notification n=new Notification.Builder(this,"network").setSmallIcon(getResources().getIdentifier("ic_module","drawable",Contract.PACKAGE)).setContentTitle("双卡网络与 VoWiFi").setContentText("监测网络与恢复条件").setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE)).build();startForeground(10,n);handler.post(loop);}
 @Override public int onStartCommand(Intent i,int flags,int id){evaluate();return START_STICKY;}
 @Override public void onDestroy(){handler.removeCallbacks(loop);super.onDestroy();}
 @Override public IBinder onBind(Intent i){return null;}
 static boolean needsRecovery(Bundle b,int s,boolean completed){
  String k=Contract.k(s,"");
  if(!b.getBoolean("enabled")||b.getBoolean("override")||!b.getBoolean(k+"intent")
    ||!b.getBoolean(k+"wfc")||!Contract.bound(b,s))return false;
  if(Contract.VENUS&&s==0&&b.getBoolean("venusFollow")&&!b.getBoolean("venusApproved")
      &&!b.getBoolean("s0.wfcAvailable")&&!b.getBoolean("s0.cell"))return true;
  boolean applied=completed||(Contract.VENUS&&b.getInt(k+"radio",-1)==0);
  return !RecoveryState.settled(b.getBoolean(k+"wfcAvailable"),b.getBoolean(k+"wfcUser"),
    b.getBoolean(k+"paused"),applied);
 }
 private void evaluate(){
  if(Coordinator.busy.get())return;Bundle b;try{b=Contract.call(this,"snapshot",null);}catch(Exception e){return;}if(lastEpoch!=b.getLong("epoch")){lastEpoch=b.getLong("epoch");java.util.Arrays.fill(failed,false);java.util.Arrays.fill(retry,0);java.util.Arrays.fill(attempts,0);}
  boolean tasks=false;long now=SystemClock.elapsedRealtime();long n=b.getLong("networkId",0);if(n!=network){network=n;stable=now;retry[0]=retry[1]=0;}
  for(int s=0;s<2;s++){String k=Contract.k(s,"");
   boolean completed=completedHal[s]==b.getLong(k+"imsHalEpoch")&&completedPid[s]==b.getInt("phonePid");
   if(!needsRecovery(b,s,completed))continue;
   tasks=true;if(!b.getBoolean("wifi")||!RecoveryState.stable(now,stable)||Contract.blocked(b,s)||failed[s]||now<retry[s])continue;
   if(Contract.VENUS&&s==0&&b.getBoolean("venusFollow")&&b.getInt("s1.subId",-1)<0){
    if(!b.getBoolean("venusIdle")||b.getBoolean("hasDraft")||!b.getBoolean("s0.imsSender")||
       !b.getBoolean("imsNetworkQueryReady")||b.getInt("s0.simState")!=android.telephony.TelephonyManager.SIM_STATE_READY||
       Coordinator.activation(b,1,false)!=VenusActivation.REOPEN||
       CountryPolicy.normalize(b.getString("s0.simCountry")).isEmpty())continue;
   }
   if(b.getBoolean(k+"paused")&&b.getInt(k+"recovery",0)==0)continue;
   final int slot=s;final long epoch=b.getLong("epoch");final boolean paused=b.getBoolean(k+"paused");if(!Coordinator.busy.compareAndSet(false,true))return;
   try{Coordinator.WORK.execute(()->{Coordinator c=new Coordinator(this,text->{});try{
    Bundle fresh=c.state();if(paused)c.verifyRestore(slot,fresh);c.prepare(slot,epoch,true);fresh=c.state();completedHal[slot]=fresh.getLong(Contract.k(slot,"imsHalEpoch"));completedPid[slot]=fresh.getInt("phonePid");attempts[slot]=0;
   }catch(Exception e){String msg=e.getMessage()==null?e.toString():e.getMessage();Bundle report=new Bundle();report.putString(Contract.k(slot,"phase"),msg);Contract.call(this,"report",report);if(msg.contains("国家码")||msg.contains("IMS 能力")||msg.contains("重新确认")||msg.contains("固件"))failed[slot]=true;else retry[slot]=SystemClock.elapsedRealtime()+RecoveryState.retry(attempts[slot]++);}
   finally{Coordinator.busy.set(false);}});}catch(RuntimeException failure){Coordinator.busy.set(false);retry[slot]=SystemClock.elapsedRealtime()+RecoveryState.retry(attempts[slot]++);}return;
  }
  if(!tasks){stopForeground(true);stopSelf();}
 }
}
