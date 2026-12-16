package android.net.wifi; public class WifiManager {
 @Deprecated public static final int WIFI_MODE_FULL_HIGH_PERF=3; public static final int WIFI_MODE_FULL_LOW_LATENCY=4;
 public WifiLock createWifiLock(int m,String t){return null;}
 public class WifiLock { public void setReferenceCounted(boolean b){} public void acquire(){} public void release(){} public boolean isHeld(){return false;} } }
