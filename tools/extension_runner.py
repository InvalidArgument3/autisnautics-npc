"""Compile a reviewed local Java strategy in a disposable, networkless JVM."""
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile


def expand(data, directory):
    name=data["extension"]
    if not isinstance(name,str) or not re.fullmatch(r"[A-Z][A-Za-z0-9]{0,47}",name):
        raise ValueError("Invalid extension")
    source=directory/(name+".java")
    if source.is_symlink() or not source.is_file() or source.stat().st_size>65536:
        raise ValueError("Unknown extension")
    jdk=Path(os.environ["JAVA_HOME"]).resolve()
    # The Java source launcher compiles from scratch on every request. No server
    # classpath, login, sockets or files from the game instance are mounted.
    task=json.dumps(data["context"]).encode()
    with tempfile.TemporaryDirectory() as scratch:
        args=["bwrap","--unshare-all","--die-with-parent","--new-session","--cap-drop","ALL",
              "--ro-bind","/usr","/usr","--symlink","usr/lib","/lib","--symlink","usr/lib","/lib64",
              "--ro-bind",str(jdk),"/jdk","--ro-bind",str(source.resolve()),"/"+name+".java",
              "--dev","/dev","--proc","/proc","--bind",scratch,"/tmp","--chdir","/tmp",
              "--clearenv","--setenv","LANG","C.UTF-8","--setenv","HOME","/tmp",
              "/usr/bin/prlimit","--cpu=10","--fsize=65536","--nofile=128","--",
              "/jdk/bin/java","-XX:ActiveProcessorCount=2","-Xmx128m","-XX:MaxMetaspaceSize=96m",
              "-XX:+DisableAttachMechanism","--source","21","/"+name+".java"]
        with tempfile.TemporaryFile() as out:
            subprocess.run(args,input=task,stderr=subprocess.DEVNULL,stdout=out,check=True,timeout=15)
            out.seek(0)
            result=out.read(6001)
    if len(result)>6000:
        raise ValueError("Oversized extension result")
    plan=json.loads(result)
    if not isinstance(plan,dict) or plan.get("action")!="plan":
        raise ValueError("Invalid extension result")
    return plan
