# Crash reports must be readable without a mapping file, so names and line numbers stay as they are in the source.
# That takes both of these. What Iris doesn't use is still left out, and that is what keeps the app small.
-dontobfuscate
-dontoptimize
-keepattributes SourceFile,LineNumberTable
