package android.content; import java.io.File; public abstract class Context {
 public static final int MODE_PRIVATE=0; public static final String WIFI_SERVICE="wifi";
 public SharedPreferences getSharedPreferences(String n,int m){return null;} public android.content.res.Resources getResources(){return null;}
 public Context getApplicationContext(){return this;} public Object getSystemService(String n){return null;} public File getFilesDir(){return null;}
 public android.content.res.AssetManager getAssets(){return null;} public ContentResolver getContentResolver(){return null;} }
