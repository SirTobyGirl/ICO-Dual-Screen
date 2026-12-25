#!/usr/bin/env python3
"""Packs a built Turnip as upstream's driver packages are: pack.py LIBRARY LLVM_STRIP MESA_SOURCE OUT_DIR"""
import json, os, subprocess, sys, tempfile, zipfile

library, strip, mesa, out = sys.argv[1:]
version = open(os.path.join(mesa, 'VERSION')).read().strip()
commit = subprocess.check_output(['git', '-C', mesa, 'rev-parse', '--short=8', 'HEAD'], text=True).strip()
meta = {'schemaVersion': 1, 'name': 'Turnip', 'description': 'The open Vulkan driver for Adreno, built from Mesa',
        'author': 'Mesa', 'packageVersion': '1', 'vendor': 'Mesa', 'driverVersion': '%s-%s' % (version, commit), 'minApi': 33,
        'libraryName': 'libvulkan_freedreno.so'}
os.makedirs(out, exist_ok=True)
with tempfile.TemporaryDirectory() as work:
    small = os.path.join(work, 'library.so')
    subprocess.check_call([strip, '--strip-unneeded', '-o', small, library])
    with zipfile.ZipFile(os.path.join(out, 'thor-turnip.zip'), 'w', zipfile.ZIP_DEFLATED) as package:
        package.writestr('meta.json', json.dumps(meta, indent=1))
        package.write(small, meta['libraryName'])
        package.write(os.path.join(mesa, 'docs/license.rst'), 'LICENSE-Mesa.txt')
print(meta['driverVersion'], os.path.getsize(os.path.join(out, 'thor-turnip.zip')))
