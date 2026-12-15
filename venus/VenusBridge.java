package io.github.wificalling.simcontrol.venus;

import android.os.Build;
import android.os.IBinder;
import java.lang.reflect.Method;
import org.json.JSONObject;

public final class VenusBridge {
    private static final class Service {
        final Class<?> api;
        final Object binder;

        Service(String name, String type) throws Exception {
            Object handle = Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, name);
            api = Class.forName("com.android.internal.telephony." + type);
            binder = Class.forName(api.getName() + "$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, handle);
            if (binder == null) throw new IllegalStateException(name + " 服务离线");
        }

        Object call(String name, Object... args) throws Exception {
            Class<?>[] types = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++)
                types[i] = args[i] instanceof Integer ? int.class :
                        args[i] instanceof Boolean ? boolean.class : String.class;
            Method method = api.getMethod(name, types);
            return method.invoke(binder, args);
        }

        void read(JSONObject out, String key, String method, Object... args) throws Exception {
            try { out.put(key, call(method, args)); }
            catch (Exception e) { out.put(key + "Error", cause(e)); }
        }
    }

    static String cause(Throwable e) {
        while (e.getCause() != null) e = e.getCause();
        return e.toString();
    }

    private final Service sub = new Service("isub", "ISub");
    private final Service phone = new Service("phone", "ITelephony");
    private VenusBridge() throws Exception {}

    int active(int slot) throws Exception {
        for (int id : (int[]) sub.call("getActiveSubIdList", false))
            if (id >= 0 && (int) sub.call("getSlotIndex", id) == slot) return id;
        return -1;
    }

    JSONObject status(int slot) throws Exception {
        int id = active(slot);
        JSONObject out = new JSONObject().put("sub", id);
        if (id < 0) return out;
        try{
            int power=(Integer)phone.call("getRadioPowerState",slot,"com.android.shell",null);
            if(power==0||power==1)out.put("radio",power==1);
            else out.put("radioError","等待基带电源状态");
        }catch(Exception e){out.put("radioError",cause(e));}
        phone.read(out, "data", "isUserDataEnabled", id);
        phone.read(out, "wfc", "isVoWiFiSettingEnabled", id);
        phone.read(out, "mode", "getVoWiFiModeSetting", id);
        phone.read(out, "roaming", "isVoWiFiRoamingSettingEnabled", id);
        phone.read(out, "roamMode", "getVoWiFiRoamingModeSetting", id);
        phone.read(out, "wifiSms", "isAvailable", id, 8, 1);
        phone.read(out, "lteSms", "isAvailable", id, 8, 0);
        phone.read(out, "ims", "isImsRegistered", id);
        phone.read(out, "wifiVoice", "isWifiCallingAvailable", id);
        phone.read(out, "lteVoice", "isAvailable", id, 1, 0);
        if (active(slot) != id) throw new IllegalStateException("SIM 已更换，请刷新");
        return out;
    }

    private void requireSingle(int id) throws Exception {
        if (id < 0 || active(0) != id || active(1) >= 0 ||
                (int)phone.call("getRadioPowerState",0,"com.android.shell",null) != 0)
            throw new IllegalStateException("请确认卡 1 单卡且蜂窝已关闭");
    }

    private void wifiOnly(int id) throws Exception {
        requireSingle(id);
        if ((int)phone.call("getVoWiFiModeSetting",id) != 0)
            phone.call("setVoWiFiModeSetting",id,0);
        requireSingle(id);
        if (!(boolean)phone.call("isVoWiFiRoamingSettingEnabled",id))
            phone.call("setVoWiFiRoamingSettingEnabled",id,true);
        requireSingle(id);
        if ((int)phone.call("getVoWiFiRoamingModeSetting",id) != 0)
            phone.call("setVoWiFiRoamingModeSetting",id,0);
        for(int i=0;i<8;i++){
            requireSingle(id);
            if ((int)phone.call("getVoWiFiModeSetting",id)==0 &&
                    (boolean)phone.call("isVoWiFiRoamingSettingEnabled",id)) {
                System.out.println("wifi-only-ready="+id);
                return;
            }
            Thread.sleep(250);
        }
        throw new IllegalStateException("等待系统应用 Wi-Fi 通话偏好超时");
    }

    JSONObject run(String[] args) throws Exception {
        JSONObject result = new JSONObject();
        if (args.length != 0) {
            if (args.length != 4) throw new IllegalArgumentException("参数错误");
            int slot = Integer.parseInt(args[0]), id = Integer.parseInt(args[1]);
            String key = args[2];
            int value = Integer.parseInt(args[3]);
            if (slot < 0 || slot > 1 || id < 0 || active(slot) != id)
                throw new IllegalStateException("SIM 已更换，请刷新");
            boolean isMode = "mode".equals(key) || "roamMode".equals(key);
            if (value < 0 || value > (isMode ? 2 : 1))
                throw new IllegalArgumentException("参数错误");
            boolean on = value == 1;
            if (on && "radio".equals(key) && (boolean)phone.call("isVoWiFiSettingEnabled",id))
                throw new IllegalStateException("请在双卡方案中切换至蜂窝");
            if (on && "wfc".equals(key) && (int)phone.call("getRadioPowerState",slot,"com.android.shell",null)!=0)
                throw new IllegalStateException("请在双卡方案中关闭同卡蜂窝");
            switch (key) {
                case "radio":
                    if (!(boolean) phone.call("setRadioForSubscriber", id, on))
                        throw new IllegalStateException("系统拒绝切换蜂窝");
                    break;
                case "data": phone.call("setDataEnabledForReason", id, 0, on, "com.android.shell"); break;
                case "wfc": phone.call("setVoWiFiSettingEnabled", id, on); break;
                case "mode": phone.call("setVoWiFiModeSetting", id, value); break;
                case "roaming": phone.call("setVoWiFiRoamingSettingEnabled", id, on); break;
                case "roamMode": phone.call("setVoWiFiRoamingModeSetting", id, value); break;
                default: throw new IllegalArgumentException("未知操作");
            }
            for (int i = 0; i < 8; i++) {
                Thread.sleep(500);
                JSONObject now = status(slot);
                if (now.getInt("sub") != id) throw new IllegalStateException("SIM 已更换");
                if (isMode ? now.optInt(key,-1) == value :
                        now.has(key) && now.getBoolean(key) == on) break;
                if (i == 7) result.put("warning", "系统回读与目标值有差异，请检查运营商配置或飞行模式");
            }
        }
        for (int s = 0; s < 2; s++) result.put("sim" + s, status(s));
        return result;
    }

    public static void main(String[] args) throws Exception {
        try {
            if (!"venus".equals(Build.DEVICE) || Build.VERSION.SDK_INT != 34)
                throw new IllegalStateException("适用机型：小米 11 · Android 14");
            VenusBridge bridge=new VenusBridge();
            if(args.length==2&&"wifi-only".equals(args[0]))bridge.wifiOnly(Integer.parseInt(args[1]));
            else System.out.println(bridge.run(args));
        } catch (Throwable e) {
            System.out.println(new JSONObject().put("error", cause(e)));
        }
    }
}
