package android.graphics; public class Paint { public static final int ANTI_ALIAS_FLAG=1, FILTER_BITMAP_FLAG=2;
 public Paint(){} public Paint(int f){} public void setFilterBitmap(boolean b){} public void setColor(int c){} public void setTextSize(float s){}
 public float getTextSize(){return 0;} public void setStrokeWidth(float w){} public int breakText(String t,boolean f,float max,float[] mw){return 0;} }
