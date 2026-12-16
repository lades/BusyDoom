package android.content; public class Intent { public static final String ACTION_OPEN_DOCUMENT="a", CATEGORY_OPENABLE="c";
 public Intent(String a){} public Intent addCategory(String c){return this;} public Intent setType(String t){return this;} public android.net.Uri getData(){return null;} }
