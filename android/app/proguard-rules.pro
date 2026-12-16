# 게임(자바스크립트)이 이름으로 부르는 기능은 이름을 바꾸거나 지우지 않는다
-keepattributes JavascriptInterface,*Annotation*
-keepclassmembers class com.jiho.emmausgil.** {
    @android.webkit.JavascriptInterface <methods>;
}
