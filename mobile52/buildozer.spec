[buildozer]
log_level = 2
warn_on_root = 0

[app]
title = 52Hz-외로운 바다위 고래
package.name = whale52hz
package.domain = io.github.kjwinfp4001
source.dir = src
source.include_exts = py,png,jpg,otf,ttf,mp3,json,txt
version = 1.0
requirements = python3,pygame,numpy
orientation = landscape
fullscreen = 1
icon.filename = %(source.dir)s/../icon.png
presplash.filename = %(source.dir)s/../presplash.png
android.presplash_color = #000000
android.api = 34
android.minapi = 24
android.build_tools_version = 34.0.0
android.ndk = 28c
android.archs = arm64-v8a, armeabi-v7a
android.accept_sdk_license = True
android.allow_backup = True
p4a.bootstrap = sdl2
p4a.branch = master
p4a.local_recipes = ./recipes
