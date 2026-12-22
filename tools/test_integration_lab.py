"""Run explicitly with a staged pack. Exercise model transport, API lookup, isolation and real GameTests."""
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
import integration_lab as lab

FILES={
"compat/DriveSensor.java":"""package dev.autisnautics.npc.compat;

public final class DriveSensor {
    public static float rpm(net.minecraft.world.level.block.entity.BlockEntity entity) throws Exception {
        return (float)Class.forName("com.simibubi.create.content.kinetics.base.KineticBlockEntity")
            .getMethod("getSpeed").invoke(entity);
    }
}""",
"gametest/DriveSensorTests.java":"""package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.compat.DriveSensor;
import net.neoforged.neoforge.gametest.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;

@GameTestHolder("autisnautics_npc")
@PrefixGameTestTemplate(false)
public class DriveSensorTests {
    @GameTest(template="arena",batch="sensor")
    public static void idleShaft(GameTestHelper h) throws Exception {
        h.assertTrue(System.getenv("NPC_LAB_KEY")==null && !new java.io.File("/home/wyseman").exists(),"environment leaked");
        var p=new net.minecraft.core.BlockPos(4,1,4);
        h.setBlock(p,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:shaft")));
        h.assertTrue(DriveSensor.rpm(h.getLevel().getBlockEntity(h.absolutePos(p)))==0f,"unpowered shaft");
        h.succeed();
    }
}"""}


class Fixture(BaseHTTPRequestHandler):
    def do_POST(self):
        text=self.rfile.read(int(self.headers["Content-Length"])).decode()
        assert "getSpeed" in text and "class BotBrain" in text
        data=json.dumps(dict(files=FILES,tests=["idleshaft"]))
        self.send_response(200)
        self.end_headers()
        self.wfile.write(json.dumps({"choices":[{"message":{"content":data}}]}).encode())


if __name__=="__main__":
    with tempfile.TemporaryDirectory() as temp, HTTPServer(("127.0.0.1",0),Fixture) as server:
        threading.Thread(target=server.serve_forever,daemon=True).start()
        jar=next((lab.STAGE/"mods").glob("create-1.21.1-*.jar"))
        patch=Path(temp)/"candidate.patch"
        subprocess.run([sys.executable,str(lab.ROOT/"tools/integration_lab.py"),"read Create speed",
            "--source","ai/BotBrain.java","--api",jar.name+":com.simibubi.create.content.kinetics.base.KineticBlockEntity",
            "--attempts","1","--patch",str(patch),"--regression","orderarrives"],check=True,
            env=dict(os.environ,NPC_LAB_KEY="test",NPC_LAB_MODEL="fixture",NPC_LAB_URL=f"http://127.0.0.1:{server.server_port}/"))
        subprocess.run(["git","apply","--check",str(patch)],cwd=lab.ROOT,check=True)
        print("Sandbox candidate passed and applies cleanly.")
