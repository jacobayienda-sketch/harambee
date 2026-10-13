# Room and Compose ship their own consumer rules.

# PDF statement import (pdfbox-android): the optional JPEG2000 decoder isn't needed for M-Pesa statements.
-dontwarn com.gemalto.jp2.**
# pdfbox loads fonts, encodings and filters by name; keep it whole so statement reading works in release builds.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-keep class com.tom_roush.harmony.** { *; }
