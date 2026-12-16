# jsoup optionally uses re2j for regex; it isn't on the classpath and isn't needed.
-dontwarn com.google.re2j.**

# PDFBox-Android loads fonts and PDF classes reflectively.
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**
