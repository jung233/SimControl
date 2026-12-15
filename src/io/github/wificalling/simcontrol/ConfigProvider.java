package io.github.wificalling.simcontrol;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import java.security.SecureRandom;
import java.util.*;

/** Device-protected configuration and ephemeral RPC. Root helpers are never exported. */
public final class ConfigProvider extends ContentProvider {
    private static final long DNS_RECONNECT_GRACE_MS=5000;
    private SharedPreferences prefs;
    @Override public void dump(java.io.FileDescriptor fd,java.io.PrintWriter out,String[] args){
        if(!self()&&getContext().checkCallingOrSelfPermission(android.Manifest.permission.DUMP)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        Bundle current;
        synchronized(this){current=snapshot();}
        for(String key:Arrays.asList("phonePid","phoneBuild","imsPid","uiPid","radioReady",
                "gateReady","wifiReconnectReady","imsNetworkQueryReady","enabled","wifi","airplane","venusBusy",
                "venusFollow","venusResume","venusApproved","venusIdle","venusRepair"))
            out.println(key+"="+current.get(key));
        out.println("phoneLive="+StatusViewModel.live(current));
        for(int s=0;s<2;s++){
            String k=Contract.k(s,"");
            out.println(k+"simBound="+Contract.bound(current,s));
            for(String field:Arrays.asList("subId","simState","simCountry","radio","wfcUser","wfcAvailable","imsRegistered",
                    "imsSender","imsHalEpoch","networkImsKnown","networkImsState","networkImsRat",
                    "imsSms","imsVoice","imsCountry","netCountryActual","phase","efsSnapshot","efsError",
                    "networkImsError","cell","wfc","intent","paused","nasState"))
                out.println(k+field+"="+current.get(k+field));
        }
    }
    private final Bundle state=new Bundle();
    private final ArrayDeque<Bundle> phone=new ArrayDeque<>(),ims=new ArrayDeque<>();
    private final Map<String,Bundle> replies=new LinkedHashMap<>();
    private long epoch=1,nonce;
    private final ReportedProcess phoneProcess=new ReportedProcess(),imsProcess=new ReportedProcess();
    @Override public boolean onCreate(){
        prefs=getContext().createDeviceProtectedStorageContext().getSharedPreferences("config",0);
        if(!prefs.contains("salt")){
            byte[] v=new byte[32];new SecureRandom().nextBytes(v);StringBuilder h=new StringBuilder();for(byte x:v)h.append(String.format("%02x",x&255));
            SharedPreferences.Editor e=prefs.edit().putString("salt",h.toString()).putBoolean("enabled",false).putBoolean("override",false);
            for(int s=0;s<2;s++){String k="s"+s+".";e.putBoolean(k+"cell",s==0).putBoolean(k+"wfc",s==1).putInt(k+"protection",2).putInt(k+"sources",1<<(1-s)).putInt(k+"recovery",0).putString(k+"ip4Service",PublicIp.V4).putString(k+"ip6Service",PublicIp.V6);}
            if(Contract.VENUS)e.putBoolean("s1.cell",true).putBoolean("s1.wfc",false);
            if(!e.commit())throw new IllegalStateException("配置保存失败");
        }
        if(Contract.VENUS){
            SharedPreferences.Editor edit=prefs.edit();
            for(int slot=0;slot<2;slot++){
                String k=Contract.k(slot,"");
                if(prefs.getBoolean(k+"wfc",false))edit.putBoolean(k+"cell",false);
                if(prefs.getBoolean("draft."+k+"wfc",false))edit.putBoolean("draft."+k+"cell",false);
            }
            commit(edit);
        }
        return true;
    }
    private boolean self(){return Binder.getCallingUid()==android.os.Process.myUid();}
    private boolean uid(String pkg){try{return Binder.getCallingUid()==getContext().getPackageManager().getApplicationInfo(pkg,0).uid;}catch(Exception e){return false;}}
    private void trusted(){if(!self()&&!uid("com.android.phone")&&!uid(Contract.IMS)&&!uid("com.android.systemui"))throw new SecurityException("Not a module process");}
    private void own(){if(!self())throw new SecurityException("Only settings app may edit");}
    private void phoneOnly(){if(!uid("com.android.phone"))throw new SecurityException("Phone UID required");}
    private Bundle snapshot(){
        Bundle b=new Bundle();
        for(Map.Entry<String,?> e:prefs.getAll().entrySet())put(b,e.getKey(),e.getValue());
        if(!b.containsKey("netCountryFix"))b.putBoolean("netCountryFix",true);
        b.putAll(state);b.putLong("epoch",epoch);
        b.putBoolean("venusBusy",Coordinator.busy.get());
        for(int s=0;s<2;s++){
            String k=Contract.k(s,"");
            if(!b.containsKey(k+"netCountryMode"))b.putInt(k+"netCountryMode",CountryPolicy.NET_MODE_AUTO);
            if(!b.containsKey(k+"netCountry"))b.putString(k+"netCountry","");
            if(Contract.VENUS){
                for(String field:Arrays.asList("country","saved.country","pending.country"))
                    b.putString(k+field,"");
                b.putBoolean(k+"fixCountry",true);
                b.putBoolean(k+"saved.fixCountry",true);
            }
            if(Contract.VENUS&&b.getInt(k+"subId",-1)>=0){
                String ack=b.getString(k+"imsCountry","");
                b.putString(k+"countrySnapshot","IMS 回应："+(ack.isEmpty()?"待确认":ack)
                        +" · EFS："+b.getString(k+"efsSnapshot","待查询"));
                b.putLong(k+"snapshotTime",Math.max(b.getLong(k+"efsTime"),b.getLong(k+"networkImsTime")));
                b.putString(k+"smsSnapshot","IMS 短信："+StatusViewModel.yes(b,k+"imsSms")
                        +" · 语音："+StatusViewModel.yes(b,k+"imsVoice"));
            }
        }
        return b;
    }
    static void put(Bundle b,String k,Object v){if(v instanceof String)b.putString(k,(String)v);else if(v instanceof Integer)b.putInt(k,(Integer)v);else if(v instanceof Long)b.putLong(k,(Long)v);else if(v instanceof Boolean)b.putBoolean(k,(Boolean)v);}
    private static void put(SharedPreferences.Editor e,String k,Object v){if(v instanceof String)e.putString(k,(String)v);else if(v instanceof Integer)e.putInt(k,(Integer)v);else if(v instanceof Long)e.putLong(k,(Long)v);else if(v instanceof Boolean)e.putBoolean(k,(Boolean)v);else throw new IllegalArgumentException("Unsupported value");}
    private void changed(){getContext().getContentResolver().notifyChange(Contract.CHANGED,null);}
    private void commit(SharedPreferences.Editor e){if(!e.commit())throw new IllegalStateException("配置保存失败");}
    private void wake(){long id=Binder.clearCallingIdentity();try{getContext().startForegroundService(new Intent(getContext(),CoordinatorService.class).setAction("reconcile"));}catch(Exception e){state.putString("serviceError",e.toString());}finally{Binder.restoreCallingIdentity(id);}}
    private void cancel(){state.remove("wifiReconnectUntil");state.remove("dnsUntil");epoch++;phone.removeIf(b->!b.getBoolean("closing",false));ims.clear();state.putString("progress","操作已取消");}
    private static final List<String> CONFIRMED=Arrays.asList("fixCountry","country","acceptedCountry","overwrite","master","home","roaming","keepSms","acceptedSms","confirmedIdentity");
    private void clearPending(SharedPreferences.Editor e,int s){String k=Contract.k(s,"");e.remove(k+"pendingIntent");for(String field:CONFIRMED)e.remove(k+"pending."+field);}
    private void clearIntent(SharedPreferences.Editor e,int s){
        e.putBoolean(Contract.k(s,"intent"),false).putBoolean(Contract.k(s,"paused"),false);
        clearPending(e,s);
        if(Contract.VENUS){
            if(s==0)e.remove("venusResume");
            state.remove(Contract.k(s,"phase"));
            for(String field:Arrays.asList("networkImsKnown","networkImsState","networkImsRat",
                    "networkImsTime","networkImsElapsed","networkImsIdentity","networkImsError",
                    "networkImsRows","networkImsDetails","networkImsPid","networkImsHal"))
                state.remove(Contract.k(s,field));
        }
    }
    @Override public synchronized Bundle call(String method,String arg,Bundle raw){
        if(Contract.VENUS&&"venusRecovery".equals(method)&&(self()||Binder.getCallingUid()==0)){
            if(Coordinator.busy.get())throw new IllegalStateException("请等待当前操作完成");
            Bundle now=snapshot();
            boolean follow=raw!=null&&raw.getBoolean("follow");
            boolean repair=raw!=null&&raw.getBoolean("repair");
            if((follow||repair)&&(!Contract.bound(now,0)||!now.getBoolean("s0.wfc")||
                now.getBoolean("s0.cell")||now.getBoolean("override")||now.getBoolean("hasDraft")||
                now.getInt("s0.subId",-1)<0||now.getInt("s1.subId",-1)>=0||
                raw.getInt("subId",-1)!=now.getInt("s0.subId",-1)))
                throw new IllegalStateException("请先确认并应用卡 1 单卡 Wi-Fi 通话方案");
            commit(prefs.edit().putBoolean("venusFollow",follow).putBoolean("venusRepair",repair).remove("venusResume"));
            changed();return Bundle.EMPTY;
        }
        if(Contract.VENUS&&"venusRelay".equals(method)&&uid("com.qualcomm.qti.cne")){
            Bundle current=snapshot(),reply=new Bundle();
            boolean active=StatusViewModel.live(current)&&current.getInt("s0.subId",-1)>=0
                &&current.getBoolean("enabled")&&!current.getBoolean("override")&&Contract.bound(current,0)
                &&current.getBoolean("s0.intent")&&current.getBoolean("s0.wfc")
                &&current.getBoolean("airplane")&&current.getInt("s0.radio",-1)==0
                &&current.getInt("s1.subId",-1)<0;
            if(active)reply.putString("iso",CountryPolicy.normalizeLower(current.getString("s0.simCountry")));
            reply.putBoolean("dns",active&&state.getLong("wifiReconnectEpoch",-1)==epoch
                &&state.getInt("wifiReconnectPid",-1)==current.getInt("phonePid",-2)
                &&SystemClock.elapsedRealtime()<state.getLong("dnsUntil",0));
            return reply;
        }
        if(Contract.VENUS&&(self()||Binder.getCallingUid()==0)&&
                Arrays.asList("reopenVenus","retryWifiOnly","syncVenusSim","syncVenusSimDns","restoreVenus").contains(method)){
            if(!Coordinator.busy.compareAndSet(false,true))throw new IllegalStateException("当前任务执行中");
            boolean queued=false;
            try{
                Bundle now=snapshot(),result=new Bundle();
                boolean restore=method.equals("restoreVenus"),dns=method.equals("syncVenusSimDns"),force=dns||method.equals("syncVenusSim");
                if(restore){
                    if(!StatusViewModel.live(now)||!now.getBoolean("airplane")||now.getInt("s0.radio",-1)!=0
                            ||now.getInt("s0.subId",-1)<0||now.getInt("s1.subId",-1)>=0||now.getBoolean("override"))
                        throw new IllegalStateException("恢复地区需要电话服务在线、卡 1 飞行模式下无线电关闭、卡 2 无活动 SIM，且方案处于受控模式");
                }else{
                    if(!now.getBoolean("enabled")||now.getBoolean("override")||now.getBoolean("hasDraft")||
                            !Contract.bound(now,0)||!now.getBoolean("s0.wfc")||now.getBoolean("s0.cell")||
                            now.getInt("s0.subId",-1)<0||now.getInt("s1.subId",-1)>=0||
                            !now.getBoolean("wifi")||Contract.blocked(now,0)||!StatusViewModel.live(now))
                        throw new IllegalStateException("请连接 Wi-Fi，应用卡 1 单卡 Wi-Fi 通话方案");
                    if(CountryPolicy.normalize(now.getString("s0.simCountry","")).isEmpty())
                        throw new IllegalStateException("等待卡 1 的 SIM 归属地区");
                    if(self() && (raw==null || !now.getString("s0.identity","").equals(raw.getString("identity"))))
                        throw new IllegalStateException("SIM 已变化，请重新确认");
                    if(method.equals("reopenVenus")&&Coordinator.activation(now,1,false)!=VenusActivation.REOPEN)
                        throw new IllegalStateException("等待卡 1 就绪、卡 2 空槽及适配固件");
                    cancel();
                    commit(prefs.edit().putBoolean("s0.intent",true).putBoolean("s0.paused",false));
                }
                long ticket=epoch;
                Coordinator.WORK.execute(()->{
                    Coordinator ctl=new Coordinator(getContext(),ignored->{});
                    try{
                        if(restore)ctl.restoreVenus(ticket);
                        else if(method.equals("reopenVenus"))ctl.prepareBatch(1,ticket,false);
                        else ctl.venusAttempt(ticket,force,dns);
                    }catch(Exception e){ctl.phase(0,"卡 1 操作结束 · "+e.getMessage());}
                    finally{Coordinator.busy.set(false);changed();}
                });
                queued=true;result.putBoolean("queued",true);changed();return result;
            }finally{if(!queued)Coordinator.busy.set(false);}
        }
        if(Contract.VENUS&&"refreshStatus".equals(method)&&Binder.getCallingUid()==0){
            Bundle result=new Bundle();
            boolean acquired=Coordinator.busy.compareAndSet(false,true);
            result.putBoolean("queued",acquired);
            if(acquired){
                try{Coordinator.WORK.execute(()->{
                    try{new Coordinator(getContext(),ignored->{}).query();}
                    catch(Exception e){android.util.Log.w("SimControl","IMS query: "+e);}
                    finally{Coordinator.busy.set(false);}
                });}catch(RuntimeException failure){Coordinator.busy.set(false);throw failure;}
            }
            return result;
        }
        trusted();Bundle b=raw==null?new Bundle():raw;
        if(method.equals("snapshot"))return snapshot();
        if((method.equals("confirm")||method.equals("activate")||method.equals("overrideClear"))&&b.containsKey("expectedEpoch")){
            if(b.getLong("expectedEpoch")!=epoch||b.getLong("editRevision")!=prefs.getLong("editRevision",0))throw new IllegalStateException("配置或网络已变化，请重新确认");
        }
        if(method.equals("editDraft")){
            own();SharedPreferences.Editor e=prefs.edit();
            for(String key:b.keySet()){
                if(!key.matches("s[01]\\.(cell|wfc|protection|sources|recovery|ssid|ip|ip4Service|ip6Service)"))throw new IllegalArgumentException("Draft field");
                put(e,"draft."+key,b.get(key));
                if(Contract.VENUS&&Boolean.TRUE.equals(b.get(key))){
                    String prefix="draft."+key.substring(0,3);
                    if(key.endsWith(".wfc"))e.putBoolean(prefix+"cell",false);
                    if(key.endsWith(".cell"))e.putBoolean(prefix+"wfc",false);
                }
            }
            e.putLong("editRevision",prefs.getLong("editRevision",0)+1);e.putBoolean("draft.enabled",true).putBoolean("hasDraft",true);commit(e);changed();return snapshot();
        }
        if(method.equals("discardDraft")){
            own();SharedPreferences.Editor e=prefs.edit();for(String key:prefs.getAll().keySet())if(key.startsWith("draft."))e.remove(key);
            e.putLong("editRevision",prefs.getLong("editRevision",0)+1);e.putBoolean("hasDraft",false);commit(e);changed();return snapshot();
        }
        if(method.equals("saveNetCountry")){
            own();SharedPreferences.Editor e=prefs.edit();
            if(b.containsKey("netCountryFix"))e.putBoolean("netCountryFix",b.getBoolean("netCountryFix",true));
            for(int slot=0;slot<2;slot++){
                String k=Contract.k(slot,"");
                if(b.containsKey(k+"netCountryMode")){int m=b.getInt(k+"netCountryMode",0);if(m<0||m>2)throw new IllegalArgumentException("无效网络国家码模式");e.putInt(k+"netCountryMode",m);}
                if(b.containsKey(k+"netCountry")){String isoInput=b.getString(k+"netCountry","").trim();String code=isoInput.isEmpty()?"":CountryPolicy.normalize(isoInput);if(!isoInput.isEmpty()&&code.isEmpty())throw new IllegalArgumentException("请填写有效的两字母国家码");e.putString(k+"netCountry",code);}
            }
            commit(e);changed();return snapshot();
        }
        if(method.equals("saveProfile")){
            own();int slot=b.getInt("slot",-1);if(slot<0||slot>1)throw new IllegalArgumentException("slot");String k=Contract.k(slot,"");
            String id=state.getString(k+"identity","");if(id.isEmpty()||!id.equals(b.getString("identity")))throw new IllegalStateException("SIM 已变化，请重新打开设置");
            SharedPreferences.Editor e=prefs.edit();
            for(String field:Arrays.asList("fixCountry","country","overwrite","master","home","roaming"))if(b.containsKey(field)){
                put(e,k+"saved."+field,b.get(field));put(e,"profile."+id+".saved."+field,b.get(field));
            }
            e.putLong("editRevision",prefs.getLong("editRevision",0)+1);commit(e);changed();return snapshot();
        }
        if(method.equals("activate")){
            own();int mask=b.getInt("mask",0);if(mask<1||mask>3||prefs.getBoolean("hasDraft",false)||prefs.getBoolean("override",false)||!prefs.getBoolean("enabled",false))throw new IllegalStateException("请先应用双卡方案");
            for(int slot=0;slot<2;slot++)if((mask&(1<<slot))!=0){String k=Contract.k(slot,"");if(!prefs.getBoolean(k+"wfc",false)||!prefs.getBoolean(k+"pendingIntent",false)||!prefs.getString(k+"pending.confirmedIdentity","").equals(state.getString(k+"identity","")))throw new IllegalStateException("请重新确认当前 SIM");}
            cancel();SharedPreferences.Editor e=prefs.edit();
            for(int slot=0;slot<2;slot++)if((mask&(1<<slot))!=0){String k=Contract.k(slot,"");String id=state.getString(k+"identity","");
                for(String field:CONFIRMED){Object value=prefs.getAll().get(k+"pending."+field);if(value!=null){put(e,k+field,value);put(e,"profile."+id+"."+field,value);}}
                e.putBoolean(k+"intent",true).putBoolean(k+"paused",false);clearPending(e,slot);
            }
            state.putLong("applyTime",System.currentTimeMillis());commit(e);changed();return snapshot();
        }
        if(method.equals("save")){
            own();cancel();SharedPreferences.Editor e=prefs.edit();
            for(String k:b.keySet()){
                if(!k.matches("s[01]\\.(cell|wfc|protection|sources|recovery|ssid|ip|ip4Service|ip6Service)")&&!k.equals("enabled"))throw new IllegalArgumentException("Invalid config key");
                put(e,"draft."+k,b.get(k));
            }
            // Saved drafts do not alter active radio/WFC policy.
            for(int slot=0;slot<2;slot++)clearPending(e,slot);e.putBoolean("hasDraft",true);commit(e);changed();return snapshot();
        }
        if(method.equals("confirm")){
            own();int s=b.getInt("slot",-1);if(s<0||s>1)throw new IllegalArgumentException("slot");
            String identity=state.getString(Contract.k(s,"identity"),"");if(identity.isEmpty()||!identity.equals(b.getString("identity")))throw new IllegalStateException("SIM 已变化，请刷新");
            SharedPreferences.Editor e=prefs.edit();String prefix=Contract.k(s,"");
            for(String k:CONFIRMED)if(b.containsKey(k)&&!k.equals("confirmedIdentity"))put(e,prefix+"pending."+k,b.get(k));
            e.putString(prefix+"pending.confirmedIdentity",identity).putBoolean(prefix+"pendingIntent",true);
            commit(e);changed();return snapshot();
        }
        if(method.equals("clearCache")){own();int slot=b.getInt("slot");SharedPreferences.Editor e=prefs.edit();for(String key:Arrays.asList("countrySnapshot","smsSnapshot","smsKeySnapshot","snapshotTime","countryRaw","efsSnapshot","snapshotMaster","snapshotHome","snapshotRoaming"))e.remove(Contract.k(slot,key));commit(e);changed();return Bundle.EMPTY;}
        if(method.equals("snapshotCache")){
            own();if(b.containsKey("cacheEpoch")&&b.getLong("cacheEpoch")!=epoch)throw new IllegalStateException("状态已变化，请重新查询");SharedPreferences.Editor e=prefs.edit();
            for(String key:b.keySet())if(key.startsWith("s0.")||key.startsWith("s1.")){int slot=key.charAt(1)-'0';if(!b.getString("cacheIdentity"+slot,"").equals(state.getString(Contract.k(slot,"identity"),"")))throw new IllegalStateException("SIM 已变化，请重新查询");}
            for(String key:b.keySet()){if(key.matches("cacheIdentity[01]")||key.equals("cacheEpoch"))continue;if(!key.matches("s[01]\\.(nasState|countrySnapshot|smsSnapshot|smsKeySnapshot|snapshotMaster|snapshotHome|snapshotRoaming|snapshotTime|countryRaw|efsSnapshot|countryDynamic|countryStored|countryPresent|countryTime|countryAttempt|countryError|countryHal|countryPid|smsTime|smsAttempt|smsError|smsHal|smsPid|snapshotCached|snapshotSmsPresent|snapshotHomeAll|snapshotRoamingAll|efsTime|efsAttempt|efsError|efsHal|efsPid)"))throw new IllegalArgumentException("Cache field");put(e,key,b.get(key));}commit(e);changed();return Bundle.EMPTY;
        }
        if(method.equals("tile")){
            if(!uid("com.android.systemui"))throw new SecurityException();cancel();SharedPreferences.Editor e=prefs.edit().putBoolean("override",true).putBoolean("enabled",true);for(int s=0;s<2;s++)clearIntent(e,s);commit(e);
            Bundle cmd=new Bundle();cmd.putString("op","airplane");cmd.putBoolean("closing",true);cmd.putLong("nonce",++nonce);phone.addFirst(cmd);changed();return Bundle.EMPTY;
        }
        if(method.equals("overrideClear")){
            own();
            for(int slot=0;slot<2;slot++){String k=Contract.k(slot,"");if(prefs.getBoolean(k+"pendingIntent",false)&&!prefs.getString(k+"pending.confirmedIdentity","").equals(state.getString(k+"identity","")))throw new IllegalStateException("SIM 已变化，请重新确认");}
            cancel();SharedPreferences.Editor e=prefs.edit().putBoolean("override",false).putBoolean("enabled",true).putBoolean("hasDraft",false);
            for(Map.Entry<String,?> entry:prefs.getAll().entrySet())if(entry.getKey().startsWith("draft.")){put(e,entry.getKey().substring(6),entry.getValue());e.remove(entry.getKey());}
            for(int slot=0;slot<2;slot++){String k=Contract.k(slot,"");boolean allow=prefs.getBoolean("draft."+k+"wfc",prefs.getBoolean(k+"wfc",false));boolean pending=prefs.getBoolean(k+"pendingIntent",false);int level=prefs.getInt("draft."+k+"protection",prefs.getInt(k+"protection",2));
                if(!allow)clearIntent(e,slot);
                else if(pending){String id=prefs.getString(k+"pending.confirmedIdentity","");for(String field:CONFIRMED){Object v=prefs.getAll().get(k+"pending."+field);if(v!=null){put(e,k+field,v);put(e,"profile."+id+"."+field,v);}}e.putBoolean(k+"intent",true).putBoolean(k+"paused",false);}
                else if(level==Policy.OFF&&prefs.getBoolean(k+"paused",false))clearIntent(e,slot);
                clearPending(e,slot);
            }
            state.putLong("applyTime",System.currentTimeMillis());commit(e);changed();return snapshot();
        }
        if(method.equals("wifiReconnectBegin")){
            phoneOnly();Bundle current=snapshot();int slot=b.getInt("slot",-1);long ticket=b.getLong("expectedEpoch",-1);
            if(slot<0||slot>1||ticket!=epoch||!current.getBoolean("enabled")||current.getBoolean("override")||!current.getBoolean("wifi")||Contract.reconnecting(current)||!Contract.bound(current,slot)||!current.getBoolean(Contract.k(slot,"intent"))||!current.getBoolean(Contract.k(slot,"wfc"))||!b.getString("identity","").equals(current.getString(Contract.k(slot,"identity"),"")))throw new IllegalStateException("Wi-Fi 重连条件已变化");
            for(int slotIndex=0;slotIndex<2;slotIndex++)if(current.getBoolean(Contract.k(slotIndex,"wfcUser"))&&Contract.blocked(current,slotIndex))throw new IllegalStateException("保护条件已触发");
            long now=SystemClock.elapsedRealtime(),until=now+WifiReconnectPolicy.MAX_MS;
            state.putLong("wifiReconnectStart",now);state.putLong("wifiReconnectUntil",until);
            state.putLong("wifiReconnectEpoch",epoch);state.putInt("wifiReconnectPid",current.getInt("phonePid",-1));
            state.putLong("wifiReconnectToken",b.getLong("token"));
            if(Contract.VENUS&&slot==0&&b.getBoolean("temporaryDns"))state.putLong("dnsUntil",until);
            else state.remove("dnsUntil");
            changed();return snapshot();
        }
        if(method.equals("wifiReconnectEnd")){
            phoneOnly();
            if(state.getLong("wifiReconnectToken",-1)==b.getLong("token",-2)){
                long now=SystemClock.elapsedRealtime();
                if(b.getBoolean("connected")&&state.containsKey("wifiReconnectUntil")&&now<state.getLong("dnsUntil",0))
                    state.putLong("dnsUntil",now+DNS_RECONNECT_GRACE_MS);
                else state.remove("dnsUntil");
                state.remove("wifiReconnectUntil");changed();
            }
            return snapshot();
        }
        if(method.equals("preparationFailed")){
            own();int slot=b.getInt("slot",-1);if(slot<0||slot>1)throw new IllegalArgumentException("slot");String k=Contract.k(slot,"");
            if(b.getLong("expectedEpoch",-1)!=epoch||!b.getString("identity","").equals(state.getString(k+"identity",""))){Bundle result=snapshot();result.putBoolean("stopped",false);return result;}
            // End this confirmed attempt before closing WFC. A persistent failure must not auto-register repeatedly.
            cancel();SharedPreferences.Editor e=prefs.edit();clearIntent(e,slot);commit(e);state.putString(k+"phase",b.getString("reason","开启流程未完成"));
            state.putLong("applyTime",0);changed();Bundle result=snapshot();result.putBoolean("stopped",true);return result;
        }
        if(method.equals("close")){
            own();int mask=b.getInt("mask",3)&3;cancel();SharedPreferences.Editor e=prefs.edit();for(int s=0;s<2;s++)if((mask&(1<<s))!=0)clearIntent(e,s);commit(e);changed();return snapshot();
        }
        if(method.equals("guard")){
            phoneOnly();int mask=b.getInt("mask",0)&3;Bundle current=snapshot();int cause=b.getInt("cause",0),eligible=0;
            for(int slot=0;slot<2;slot++)if((mask&(1<<slot))!=0&&current.getInt(Contract.k(slot,"protection"),2)!=Policy.OFF){
                if(cause==1&&!Contract.blocked(current,slot))continue;
                if(cause==2&&(!current.getBoolean(Contract.k(slot,"wfc"))||current.getInt(Contract.k(slot,"protection"),2)!=Policy.STRICT||WifiReconnectPolicy.ignoreLost(Contract.reconnecting(current),current.getBoolean("wifi"),current.getLong("networkId"),b.getLong("lostNetwork"))))continue;
                eligible|=1<<slot;
            }
            mask=eligible;if(mask==0){Bundle result=snapshot();result.putInt("guardAppliedMask",0);return result;}cancel();SharedPreferences.Editor e=prefs.edit();
            for(int s=0;s<2;s++)if((mask&(1<<s))!=0){String k=Contract.k(s,"");boolean auto=RecoveryState.pause(prefs.getInt(k+"protection",2),prefs.getInt(k+"recovery",0),prefs.getBoolean(k+"intent",false));e.putBoolean(k+"paused",auto);if(!auto)e.putBoolean(k+"intent",false);state.putString(k+"phase",b.getString("reason","保护关闭"));}
            commit(e);changed();wake();Bundle result=snapshot();result.putInt("guardAppliedMask",mask);return result;
        }
        if(method.equals("external")){phoneOnly();int s=b.getInt("slot",-1);if(s<0||s>1)throw new IllegalArgumentException();if(b.getBoolean("close",false)){cancel();SharedPreferences.Editor e=prefs.edit();clearIntent(e,s);commit(e);}else state.putString(Contract.k(s,"phase"),"等待确认，请打开双卡配置");changed();return snapshot();}
        if(method.equals("report")){
            String role=b.getString("role","");if(role.equals("phone")){phoneOnly();if(phoneProcess.update(b.containsKey("phonePid")?b.getInt("phonePid"):null))epoch++; }
            else if(role.equals("ims")){if(!uid(Contract.IMS))throw new SecurityException();if(imsProcess.update(b.containsKey("imsPid")?b.getInt("imsPid"):null))epoch++;}
            else if(role.equals("ui")){if(!uid("com.android.systemui"))throw new SecurityException();}
            else own();
            if(role.isEmpty())for(String key:b.keySet())if(!key.matches("s[01]\\.(phase|lastIp|ipTime|ipNetwork)|progress|serviceError"))throw new IllegalArgumentException("App status field");
            SharedPreferences.Editor e=prefs.edit();boolean edited=false;
            for(String k:b.keySet()){
                if(k.equals("role"))continue;
                if(Contract.VENUS&&role.equals("phone")&&(k.equals("venusApproved")||k.equals("venusIdle"))){
                    state.putBoolean(k,b.getBoolean(k));continue;
                }
                if(role.equals("phone")&&!k.matches("s[01]\\.(identity|subId|simName|operator|simCountry|simState|radio|wwan|data|wfcUser|wfcAvailable|imsRegistered|imsCapabilities|cellRegistration|cellVoice|cellData|networkType|roamingState|dataConnection|servingOperator|networkTime|networkError|networkConflict|imsCapsKnown|imsVoice|imsVideo|imsSms|localeCountry|netCountryActual|netCountryTarget)|phonePid|phoneTime|phoneBuild|wifi|wifiEnabled|airplane|ssid|networkId|vpn|defaultData|radioReady|gateReady|guardError|wifiReconnectReady|netCountryReady|defaultNetCountry|detectorCountry"))throw new IllegalArgumentException("Phone report field "+k);
                if(role.equals("ims")&&k.matches("s[01]\\.imsHalEpoch")&&state.containsKey(k)&&state.getLong(k)!=b.getLong(k))epoch++;
                if(role.equals("ims")&&!k.matches("imsPid|imsTime|imsRefreshReady|imsNetworkQueryReady|s[01]\\.(imsSender|imsCountry|imsHalEpoch|networkImsKnown|networkImsError|networkImsTime|networkImsElapsed|networkImsHal|networkImsPid|networkImsIdentity|networkImsState|networkImsRat|networkImsRows|networkImsDetails)"))throw new IllegalArgumentException("IMS report field");
                if(role.equals("ui")&&!k.equals("uiPid"))throw new IllegalArgumentException();
                if(k.matches("s[01]\\.identity")&&!state.getString(k,prefs.getString(k+"lastIdentity","")).equals(b.getString(k,""))){
                    int s=k.charAt(1)-'0';String prefix=Contract.k(s,"");String identity=b.getString(k,"");epoch++;clearIntent(e,s);edited=true;
                    if(Contract.VENUS){
                        if(s==0&&prefs.getBoolean("venusFollow",false)&&!prefs.getBoolean("s0.paused",false)
                                &&(prefs.getBoolean("s0.intent",false)||prefs.getBoolean("venusResume",false)))
                            e.putBoolean("venusResume",true);
                        state.remove("dnsUntil");state.remove("wifiReconnectUntil");
                        state.putString(prefix+"phase",identity.isEmpty()?"等待 SIM 插入":"请确认当前 SIM 并开启 Wi-Fi 通话");
                        state.remove(prefix+"imsCountry");
                        e.remove(prefix+"nasState");
                    }
                    for(String key:Arrays.asList("fixCountry","country","acceptedCountry","overwrite","master","home","roaming","keepSms","acceptedSms","confirmedIdentity")){
                        Object v=prefs.getAll().get("profile."+identity+"."+key);if(v!=null)put(e,prefix+key,v);else e.remove(prefix+key);
                    }
                    for(String key:prefs.getAll().keySet())if(key.startsWith(prefix+"saved.")||key.startsWith(prefix+"country")&&!key.equals(prefix+"country")||key.startsWith(prefix+"sms")||key.startsWith(prefix+"snapshot")||key.startsWith(prefix+"efs"))e.remove(key);
                    for(String field:Arrays.asList("fixCountry","country","overwrite","master","home","roaming")){Object value=prefs.getAll().get("profile."+identity+".saved."+field);if(value!=null)put(e,prefix+"saved."+field,value);}
                    for(String key:Arrays.asList("countrySnapshot","smsSnapshot","smsKeySnapshot","snapshotTime","countryRaw","efsSnapshot","snapshotMaster","snapshotHome","snapshotRoaming"))e.remove(prefix+key);
                }
                if(k.matches("s[01]\\.identity")){if(!prefs.getString(k+"lastIdentity","").equals(b.getString(k,""))){e.putString(k+"lastIdentity",b.getString(k,""));edited=true;}}
                put(state,k,b.get(k));
            }if(edited)commit(e);
            if(Contract.VENUS&&role.equals("phone")&&prefs.getBoolean("venusResume",false)){
                Bundle now=snapshot();
                String id=now.getString("s0.identity","");
                if(VenusActivation.canResume(now.getBoolean("venusFollow"),now.getBoolean("venusResume"),
                     now.getBoolean("enabled")&&!now.getBoolean("override")&&!now.getBoolean("hasDraft")
                     &&now.getBoolean("s0.wfc")&&!now.getBoolean("s0.cell"),
                     Coordinator.activation(now,1,false)==VenusActivation.REOPEN,
                     !id.isEmpty()&&now.getInt("s0.simState")==android.telephony.TelephonyManager.SIM_STATE_READY
                     &&!CountryPolicy.normalize(now.getString("s0.simCountry")).isEmpty()&&now.getBoolean("venusIdle"),
                     now.getBoolean("airplane")&&now.getInt("s0.radio",-1)==0,Contract.blocked(now,0))){
                    epoch++;
                    commit(prefs.edit().remove("venusResume").putString("s0.confirmedIdentity",id)
                        .putBoolean("s0.intent",true).putBoolean("s0.paused",false));
                    state.putString("s0.phase","当前 SIM 已就绪，等待 Wi-Fi 通话恢复");
                }
            }
            changed();return snapshot();
        }
        if(method.equals("command")){
            own();String route=b.getString("route","");if(!route.equals("phone")&&!route.equals("ims"))throw new IllegalArgumentException();
            if(b.getLong("epoch",-1)!=epoch)throw new IllegalStateException("操作条件已改变，请重试");
            Bundle cmd=new Bundle(b);long n=++nonce;cmd.putLong("nonce",n);if(route.equals("phone"))phone.add(cmd);else ims.add(cmd);Bundle r=new Bundle();r.putLong("nonce",n);return r;
        }
        if(method.equals("poll")){
            String role=b.getString("role","");if(role.equals("phone")){phoneOnly();return phone.isEmpty()?Bundle.EMPTY:phone.removeFirst();}
            if(role.equals("ims")){if(!uid(Contract.IMS))throw new SecurityException();return ims.isEmpty()?Bundle.EMPTY:ims.removeFirst();}throw new SecurityException();
        }
        if(method.equals("reply")){
            if(!uid("com.android.phone")&&!uid(Contract.IMS))throw new SecurityException();String n=Long.toString(b.getLong("nonce"));replies.put(n,new Bundle(b));if(replies.size()>64)replies.remove(replies.keySet().iterator().next());return Bundle.EMPTY;
        }
        if(method.equals("result")){own();return replies.getOrDefault(Long.toString(b.getLong("nonce")),Bundle.EMPTY);}
        if(method.equals("recovered")){own();int s=b.getInt("slot");commit(prefs.edit().putBoolean(Contract.k(s,"paused"),false));changed();return snapshot();}
        if(method.equals("wake")){
            phoneOnly();
            if(Contract.VENUS){
                if(Coordinator.busy.get())return Bundle.EMPTY;
                Bundle current=snapshot();
                if(!CoordinatorService.needsRecovery(current,0,false)
                        &&!CoordinatorService.needsRecovery(current,1,false))return Bundle.EMPTY;
            }
            wake();return Bundle.EMPTY;
        }
        if(method.equals("migrate")){own();if(!prefs.getBoolean("migrated",false)){SharedPreferences.Editor e=prefs.edit().putBoolean("migrated",true).putBoolean("enabled",b.getBoolean("enabled",false));for(String k:b.keySet())if(k.matches("s[01]\\.(cell|wfc|protection|sources)"))put(e,k,b.get(k));commit(e);changed();}return snapshot();}
        throw new IllegalArgumentException("Unknown operation");
    }
    @Override public Cursor query(Uri u,String[]p,String s,String[]a,String o){throw new UnsupportedOperationException();}
    @Override public String getType(Uri u){return null;}
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[]a){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[]a){throw new UnsupportedOperationException();}
}
