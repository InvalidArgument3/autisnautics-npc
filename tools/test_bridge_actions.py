"""Exercise the bridge action list offline so new mod actions cannot silently drift."""
import ast
import json
from pathlib import Path
import unittest


class BridgeActions(unittest.TestCase):
    def test_worker_actions_match_server_schema(self):
        tools = Path(__file__).resolve().parent
        request = tools.parent / "src/main/java/dev/autisnautics/npc/llm/Request.java"
        schema = request.read_text().split('TOOL_SCHEMA = """', 1)[1].split('"""', 1)[0]
        actions = json.loads(schema)["properties"]["action"]["enum"]
        module = ast.parse((tools / "npc_astra.py").read_text())
        allowed = next(ast.literal_eval(node.value) for node in module.body
                       if isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name)
                       and node.targets[0].id == "ACTIONS")
        self.assertCountEqual(actions, allowed)


if __name__ == "__main__":
    unittest.main()
