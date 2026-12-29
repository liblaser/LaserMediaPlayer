# R8's rules for the release build, beside Android's own
# (proguard-android-optimize.txt) and those the libraries carry.

# libVLC's native code finds these classes, their methods and their fields by
# name, and calls back into them.
-keep class org.videolan.libvlc.** { *; }

# The names are kept: LMP's source is public, there is nothing to hide, and
# the stack trace of a crash reads as it is, without the mapping file of the
# build it comes from. Most of the APK is native code anyway.
-dontobfuscate

# Nothing for the Blu-ray menus in Java: libbluray's jars are assets, already
# dex, which R8 does not see. They are loaded, and the disc's classes with
# them, through class loaders whose parent is the system's: neither finds a
# class of the app's, nor needs one.
#
# Nor for LaserDrive's native methods: Android's rules keep them.
