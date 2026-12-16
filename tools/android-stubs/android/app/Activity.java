package android.app; import android.content.*; import android.view.*; public class Activity extends Context {
 public static final int RESULT_OK=-1;
 protected void onCreate(android.os.Bundle b){} protected void onResume(){} protected void onPause(){} public void onWindowFocusChanged(boolean f){}
 @Deprecated public void onBackPressed(){} public boolean moveTaskToBack(boolean b){return true;} public Window getWindow(){return null;}
 public void setContentView(View v){} public boolean isFinishing(){return false;} public void startActivityForResult(Intent i,int c){}
 protected void onActivityResult(int a,int b,Intent d){} public void finishAndRemoveTask(){}
 public boolean onKeyDown(int k,KeyEvent e){return false;} public boolean onKeyUp(int k,KeyEvent e){return false;} }
