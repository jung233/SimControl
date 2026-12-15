package io.github.wificalling.simcontrol;
/** A short lease exempts only Wi-Fi loss caused by our own reconnect. */
final class WifiReconnectPolicy {
 static final long MAX_MS=25000;
 static boolean reconnected(long oldHandle,long reported,long live,int savedId,int currentId){
  if(reported==0||reported==oldHandle||reported!=live||currentId<0)return false;
  if(currentId!=savedId)throw new IllegalStateException("Wi-Fi 已切换到其他网络");
  return true;
 }
 static boolean valid(long now,long start,long until,long ownerEpoch,long currentEpoch,int ownerPid,int currentPid,boolean enabled,boolean override){
  return enabled&&!override&&start>0&&now>=start&&until>now&&until-start<=MAX_MS&&ownerEpoch==currentEpoch&&ownerPid>0&&ownerPid==currentPid;
 }
 static boolean blocks(int level,int sources,int data,boolean wifi,boolean exemption){return Policy.blocks(level,sources,data,wifi||exemption);}
 static boolean ignoreLost(boolean exemption,boolean connected,long currentNetwork,long lostNetwork){return exemption||connected&&currentNetwork!=lostNetwork;}
}
