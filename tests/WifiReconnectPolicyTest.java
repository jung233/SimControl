package io.github.wificalling.simcontrol;
public final class WifiReconnectPolicyTest {
 public static void main(String[] args){
  assert !WifiReconnectPolicy.reconnected(10,10,11,3,-1);
  assert !WifiReconnectPolicy.reconnected(10,11,11,3,-1);
  assert !WifiReconnectPolicy.reconnected(10,11,12,3,3);
  assert WifiReconnectPolicy.reconnected(10,11,11,3,3);
  try {WifiReconnectPolicy.reconnected(10,11,11,3,4);throw new AssertionError();}
  catch(IllegalStateException expected){}
  assert WifiReconnectPolicy.valid(1100,1000,26000,7,7,3052,3052,true,false);
  assert !WifiReconnectPolicy.valid(26000,1000,26000,7,7,3052,3052,true,false);
  assert !WifiReconnectPolicy.valid(1100,1000,26001,7,7,3052,3052,true,false);
  assert !WifiReconnectPolicy.valid(999,1000,26000,7,7,3052,3052,true,false);
  assert !WifiReconnectPolicy.valid(1100,0,26000,7,7,3052,3052,true,false);
  assert !WifiReconnectPolicy.valid(1100,1000,26000,7,8,3052,3052,true,false);
  assert !WifiReconnectPolicy.valid(1100,1000,26000,7,7,3052,4052,true,false);
  assert !WifiReconnectPolicy.valid(1100,1000,26000,7,7,-1,-1,true,false);
  assert !WifiReconnectPolicy.valid(1100,1000,26000,7,7,3052,3052,false,false);
  assert !WifiReconnectPolicy.valid(1100,1000,26000,7,7,3052,3052,true,true);
  int checks=0;for(int level=0;level<=2;level++)for(int sources=0;sources<4;sources++)for(int data=0;data<4;data++)for(boolean wifi:new boolean[]{false,true})for(boolean exempt:new boolean[]{false,true}){
   boolean blocked=WifiReconnectPolicy.blocks(level,sources,data,wifi,exempt);
   boolean expected=level!=Policy.OFF&&((sources&data)!=0||level==Policy.STRICT&&!wifi&&!exempt);
   assert blocked==expected;
   if(level!=Policy.OFF&&(sources&data)!=0)assert blocked:"Reconnect must never suppress data protection";
   if(!exempt)assert blocked==Policy.blocks(level,sources,data,wifi);checks++;
  }
  assert WifiReconnectPolicy.ignoreLost(true,false,0,100);
  assert WifiReconnectPolicy.ignoreLost(false,true,101,100):"Ignore late notification for the old network";
  assert !WifiReconnectPolicy.ignoreLost(false,true,100,100):"Real loss must be protected even before the periodic snapshot catches up";
  assert !WifiReconnectPolicy.ignoreLost(false,false,0,100):"Timeout or cancelled reconnect restores protection";
  System.out.println("PASS: "+checks+" protection combinations; Wi-Fi-only exemption, both data sources, expiry, cancellation, process restart, normal loss and late old-network callback");
 }
}
