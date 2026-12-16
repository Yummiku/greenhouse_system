# qmake 备用工程（本机没有 CMake，用 Qt 6.7.3 MinGW 64-bit 直接构建）
#
# 用法（cmd，在 collector 目录下）：
#   call "C:\Qt\6.7.3\mingw_64\bin\qtenv2.bat"
#   qmake collector.pro
#   mingw32-make -j4
#   生成 release\collector.exe

lessThan(QT_MAJOR_VERSION, 6): error("Qt 6.5 or newer is required; use the Qt 6 qmake kit.")
equals(QT_MAJOR_VERSION, 6):lessThan(QT_MINOR_VERSION, 5): error("Qt 6.5 or newer is required.")

QT += core gui widgets network

CONFIG += c++17
CONFIG -= app_bundle
TEMPLATE = app
TARGET = collector

INCLUDEPATH += src

SOURCES += \
    src/AlarmMonitor.cpp \
    src/main.cpp \
    src/CollectorClient.cpp \
    src/CollectorConfig.cpp \
    src/CollectorTypes.cpp \
    src/CollectorWindow.cpp \
    src/SampleGenerator.cpp

HEADERS += \
    src/AlarmMonitor.h \
    src/CollectorClient.h \
    src/CollectorConfig.h \
    src/CollectorTypes.h \
    src/CollectorWindow.h \
    src/SampleGenerator.h

win32 {
    CONFIG(debug, debug|release) {
        DESTDIR = debug
    } else {
        DESTDIR = release
    }
}
