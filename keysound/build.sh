set -e
P=x86_64-w64-mingw32
$P-gcc-posix -O2 -c ma.c -o ma.o
$P-windres app.rc app.o
$P-g++-posix -O2 -std=c++17 -municode -mwindows -static -s main.cpp ma.o app.o -o KeySound.exe -lgdiplus -lcomdlg32 -limm32 -lole32 -lshell32 -lgdi32 -luuid
