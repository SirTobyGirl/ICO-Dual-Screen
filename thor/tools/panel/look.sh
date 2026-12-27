#!/bin/bash
# Draws the lower screen's pages on the PC, through small stand-ins for Android's drawing: look.sh OUTFOLDER ROOMDUMP
# (a room dump: files/thor-dump.bin of a debug build). It shows the layout; fonts and shades are only near.
set -e
here=$(cd "$(dirname "$0")" && pwd); java=$here/../../java/io/github/sirtobygirl/ico; classes=$(mktemp -d); trap 'rm -rf "$classes"' EXIT
javac -d "$classes" $(find "$here/stand-in" -name '*.java') "$java"/{ThorPanelView,ThorFamily,ThorTheme,ThorMap,ThorRoom,ThorState,ThorGhosts,ThorTogether,ThorLink,DemoView,DemoWorld}.java
java -Djava.awt.headless=true -cp "$classes" io.github.sirtobygirl.ico.Look "$1" "$2"
