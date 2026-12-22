"""Offline lab only. Run after exporting the synthetic JUnit trace."""
import json
import os
import pathlib
import time
import urllib.request
import urllib.error

root = pathlib.Path(__file__).resolve().parents[1]
out = root.parent / (root.name + "-evidence")
trace = json.loads((out / "trace.json").read_text())
if trace != {"goal":"navigate","positions":[[2,5,3],[3,5,3],[2,5,3],[3,5,3]],"weapon":"none","health":20,"death":"","actions":["blocked"],"delta":{},"missing":False}:
    raise ValueError("expected synthetic navigation failure")
base = "http://192.168.1.37:8089/v1/"
headers = {"Authorization": "Bearer " + os.environ["NPC_LAB_KEY"], "Content-Type": "application/json"}
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


client = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())


def call(path, data=None):
    request = urllib.request.Request(base + path, data and json.dumps(data).encode(), headers)
    with client.open(request, timeout=180) as response:
        return json.loads(response.read(1048576))


def choice(*values):
    return {"type": "string", "enum": list(values)}


fields = dict(id=choice("path"), version={"type": "integer", "enum": [1]},
              status=choice("candidate"), preconditions=choice("stuck"),
              steps={"type": "array", "items": choice("backoff", "detour", "advance"),
                     "minItems": 1, "maxItems": 4},
              abort_if=choice("unsafe"), postconditions=choice("arrived"))
schema = dict(type="object", properties=fields, required=list(fields), additionalProperties=False)
prompt = ("Recover from this raw failure. Return only one JSON skill. The goal is east. "
          "Advance walks east until blocked or at goal x. Detour steps one lane north past "
          "the wall's width; it needs one block clearance to turn. Backoff moves one west. "
          "Minimize steps and reach goal x safely. Trace: " + json.dumps(trace)
          + " Schema: " + json.dumps(schema))
models = [m["id"] for m in call("models")["data"]]
for i, model in enumerate(models):
    row = dict(model=model, trace=trace, schema=schema)
    start = time.monotonic()
    try:
        response = call("chat/completions", dict(model=model, temperature=0, max_tokens=2048,
                        messages=[dict(role="user", content=prompt)],
                        response_format=dict(type="json_schema", json_schema=dict(
                            name="recovery", strict=True, schema=schema))))
        row["response"] = response
        answer = response["choices"][0]
        if answer["finish_reason"] == "stop":
            row["proposal"] = answer["message"]["content"]
    except (OSError, ValueError, KeyError, IndexError, TypeError) as error:
        row["error"] = getattr(error, "code", type(error).__name__)
    row["ms"] = round(1000 * (time.monotonic() - start))
    (out / f"model-{i}.json").write_text(json.dumps(row), encoding="utf8")
    print(model, row["ms"], row.get("error"), row.get("response", {}).get("usage"), row.get("proposal"), flush=True)
