package io.github.wificalling.simcontrol.venus;
import android.os.IBinder;
import android.os.Build;
import android.net.Network;
import android.net.LinkProperties;
import io.github.wificalling.simcontrol.CountryPolicy;

public final class VenusDns {
    private static Object binder(String service,String type)throws Exception{
        Object handle=Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,service);
        return Class.forName(type+"$Stub").getMethod("asInterface",IBinder.class).invoke(null,handle);
    }
    public static void main(String[] args){
        try{run(args);}catch(Throwable e){while(e.getCause()!=null)e=e.getCause();System.err.println(e);System.exit(1);}
    }
    private static void run(String[] args)throws Exception{
        if(!"venus".equals(Build.DEVICE)||Build.VERSION.SDK_INT!=34||args.length!=2||!"test".equals(args[0]))throw new IllegalArgumentException();
        long handle=Long.parseLong(args[1]);
        String cm="android.net.IConnectivityManager";
        Object conn=binder("connectivity",cm);
        Network net=null;
        LinkProperties lp=null;
        java.lang.reflect.Method getLinkProperties=Class.forName(cm).getMethod("getLinkProperties",Network.class);
        Network[] networks=(Network[])Class.forName(cm).getMethod("getAllNetworks").invoke(conn);
        for(Network candidate:networks){
            if(candidate.getNetworkHandle()!=handle)continue;
            LinkProperties candidateProperties=(LinkProperties)getLinkProperties.invoke(conn,candidate);
            if(candidateProperties!=null&&"wlan0".equals(candidateProperties.getInterfaceName())){
                net=candidate;
                lp=candidateProperties;
                break;
            }
        }
        if(net==null||lp==null||lp.isPrivateDnsActive()||
            lp.getPrivateDnsServerName()!=null||!lp.getDnsServers().isEmpty())throw new IllegalStateException("仅适用于当前 Wi-Fi 缺少 DNS 的情况");
        int id;
        try { id=(Integer)Network.class.getMethod("getNetId").invoke(net); }
        catch (NoSuchMethodException missing) { id=Network.class.getField("netId").getInt(net); }
        if(id<=0)throw new IllegalStateException("Wi-Fi 网络编号无效");
        Class<?> type=Class.forName("android.net.connectivity.android.net.ResolverParamsParcel");
        Object p=type.newInstance();
        type.getField("netId").setInt(p,id);
        type.getField("sampleValiditySeconds").setInt(p,1800);
        type.getField("successThreshold").setInt(p,25);
        type.getField("minSamples").setInt(p,8);
        type.getField("maxSamples").setInt(p,64);
        type.getField("baseTimeoutMsec").setInt(p,3000);
        type.getField("retryCount").setInt(p,2);
        type.getField("transportTypes").set(p,new int[]{1});
        type.getField("interfaceNames").set(p,new String[]{"wlan0"});
        type.getField("servers").set(p,new String[]{"1.1.1.1","223.5.5.5"});
        type.getField("domains").set(p,new String[0]);
        type.getField("tlsName").set(p,"");
        type.getField("tlsServers").set(p,new String[0]);
        Class<?> api=Class.forName("android.net.connectivity.android.net.IDnsResolver");
        api.getMethod("setResolverConfiguration",type).invoke(binder("dnsresolver",api.getName()),p);
        String numeric=(String)Class.forName("android.os.SystemProperties").getMethod("get",String.class)
                .invoke(null,"gsm.sim.operator.numeric");
        String host=CountryPolicy.epdg(numeric.split(",",-1)[0]);
        if(host.isEmpty())throw new IllegalStateException("等待 SIM 运营商代码");
        System.out.println("wifi="+id+" epdg="+net.getAllByName(host).length);
    }
}
