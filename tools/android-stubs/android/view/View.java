package android.view; public class View { public View(android.content.Context c){}
 public static final int SYSTEM_UI_FLAG_IMMERSIVE_STICKY=4096,SYSTEM_UI_FLAG_FULLSCREEN=4,SYSTEM_UI_FLAG_HIDE_NAVIGATION=2,SYSTEM_UI_FLAG_LAYOUT_STABLE=256,SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN=1024,SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION=512;
 public interface OnClickListener { void onClick(View v); } public interface OnTouchListener { boolean onTouch(View v, MotionEvent e); }
 public void setOnClickListener(OnClickListener l){} public void setOnTouchListener(OnTouchListener l){} public void setAlpha(float a){}
 public void setBackground(android.graphics.drawable.Drawable d){} public void setBackgroundColor(int c){} public void setLayoutParams(ViewGroup.LayoutParams p){}
 public void postInvalidateOnAnimation(){} public int getWidth(){return 0;} public int getHeight(){return 0;} protected void onDraw(android.graphics.Canvas c){}
 public void setId(int id){} public void setPadding(int a,int b,int c,int d){} @Deprecated public void setSystemUiVisibility(int v){} }
