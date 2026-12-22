"""One offline request per command. Invalid or unavailable orders leave the team idle."""
import json, os, sys, time, urllib.request
from pathlib import Path

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None

def unique(pairs):
    if len(dict(pairs)) != len(pairs):
        raise ValueError()
    return dict(pairs)

def parse(model, command):
    base = dict(item="minecraft:diamond", count=1, zone="below_ocean", airReserve=80)
    props = {k: {"type": "integer" if type(v) is int else "string", "enum":[v]} for k,v in base.items()}
    props["hint"] = {"type":"string","enum":["auto","shaft","dive"]}
    schema = dict(type="object", properties=props, required=list(props), additionalProperties=False)
    data = dict(model=model, temperature=0, max_tokens=1024, chat_template_kwargs={"enable_thinking":False},
        messages=[dict(role="system",content="Parse one diamond from under the sea. Default count 1, hint auto unless gravel shaft (shaft) or bubble dive (dive). Air reserve 80. Return JSON only. "+json.dumps(schema)),
                  dict(role="user",content=command)],
        response_format=dict(type="json_schema",json_schema=dict(name="order",strict=True,schema=schema)))
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())
    try:
        req = urllib.request.Request(os.environ["NPC_LAB_CHAT_URL"],json.dumps(data).encode(),
            {"Authorization":"Bearer "+os.environ["NPC_LAB_KEY"],"Content-Type":"application/json"})
        with client.open(req,timeout=120) as response:
            raw = json.loads(response.read(1048576))["choices"][0]["message"]["content"]
        obj = json.loads(raw,object_pairs_hook=unique)
        if isinstance(obj,dict) and obj.keys()==props.keys() and all(
                type(obj[k]) is type(p["enum"][0]) and obj[k] in p["enum"] for k,p in props.items()):
            return obj
    except (OSError,ValueError,KeyError,IndexError,TypeError):
        pass
    return None

if __name__ == "__main__":
    order_file = Path(sys.argv[1])
    if len(sys.argv) == 4:
        result = parse(sys.argv[2],sys.argv[3])
        if result is None:
            sys.exit("No valid order. Team remains idle.")
        with order_file.open("x") as out:
            json.dump(result,out)
        sys.exit()
    if len(sys.argv) != 2:
        sys.exit("Expected a fresh order path and optionally model and command")
    for model in ["qwen4-35b-a3b-iq2-fast","muse-glimmer-1.5-30b"]:
        for suffix in ["",", use a gravel shaft"]:
            start=time.monotonic()
            result=parse(model,"go get me diamonds from under the sea"+suffix)
            print(model, suffix or "plain", round(time.monotonic()-start,2),result,flush=True)
            if not suffix and result and result["hint"]=="auto" and not order_file.exists():
                order_file.write_text(json.dumps(result))
