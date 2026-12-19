import unittest
from unittest.mock import patch
from harness import ApiClient, RunningServer


class AssistTest(unittest.TestCase):
    def setUp(self):
        self.server = RunningServer()
        self.server.__enter__()
        self.addCleanup(self.server.__exit__, None, None, None)
        self.client = ApiClient(self.server.port)
        self.elder, self.family = self.server.tokens
        self.invite = self.post(self.elder, "invite")
        self.et = self.invite["ticket"]

    def post(self, token, op, status=200, **body):
        if op in ("invite", "preview"): body.setdefault("protocol", "guide-v1")
        res = self.client.request("POST", "/api/v1/assist/" + op, token=token, body=body)
        self.assertEqual(res.status, status, res.json)
        return res.json

    def send(self):
        with patch("anban.assist.classify", return_value={"action":"GUIDE","guide":"带水杯","title":"出门清单"}):
            preview = self.post(self.family, "preview", code=self.invite["code"], text="列一个出门清单")
        self.ft = preview["ticket"]
        self.post(self.family, "send", ticket=self.ft)
        self.post(self.family, "send", 409, ticket=self.ft)
        self.post(self.family, "preview", 410, code=self.invite["code"], text="重复")

    def test_roles_and_result(self):
        self.post(self.family, "invite", 403)
        self.post(self.family, "status", 410, ticket=self.et)
        self.post(self.elder, "result", 409, ticket=self.et, result="DONE")
        self.send()
        self.post(self.family, "accept", 403, ticket=self.ft)
        self.post(self.elder, "accept", ticket=self.et)
        self.post(self.elder, "accept", 409, ticket=self.et)
        self.post(self.elder, "result", 409, ticket=self.et, result="OTHER")
        for value in ["DONE", "DONE"]:
            self.post(self.elder, "result", ticket=self.et, result=value)
            self.assertEqual(self.post(self.family, "status", ticket=self.ft)["state"], value)
        files = list((self.server.data_dir / "conversations").glob("*.md"))
        self.assertEqual(len(files), 1)
        self.assertIn("列一个出门清单", files[0].read_text(encoding="utf8"))

    def test_settings(self):
        from anban.assist import parse_plan, AssistError
        self.post(self.elder, "invite", 422, protocol="old")
        with self.assertRaises(AssistError):
            parse_plan('{"action":"FONT_UP","guide":"do it"}')
        with self.assertRaises(AssistError):
            parse_plan('{"action":"WIFI","guide":"网络","url":"other"}')
        plan = parse_plan('{"action":"WIFI","guide":"选择熟悉的网络"}')
        with patch("anban.assist.classify", return_value=plan):
            preview = self.post(self.family, "preview", code=self.invite["code"], text="连无线网络")
        self.assertNotIn("plan", self.post(self.elder, "status", ticket=self.et))
        self.post(self.family, "send", ticket=preview["ticket"])
        self.assertEqual(self.post(self.elder, "status", ticket=self.et)["plan"], plan)
        self.post(self.elder, "accept", ticket=self.et)
        self.post(self.elder, "result", 409, ticket=self.et, result="DONE")
        self.post(self.elder, "result", ticket=self.et, result="OPENED")
        self.assertEqual(self.post(self.family, "status", ticket=preview["ticket"])["state"], "OPENED")

    def test_decline(self):
        self.send()
        self.post(self.elder, "decline", ticket=self.et)
        self.post(self.elder, "accept", 409, ticket=self.et)

    def test_cancel(self):
        self.send()
        self.post(self.family, "cancel", ticket=self.ft)
        self.post(self.elder, "accept", 409, ticket=self.et)

    def test_expiry(self):
        self.send()
        self.server.httpd.assist.sessions[self.invite["code"]]["expires"] -= 121
        self.post(self.elder, "accept", 409, ticket=self.et)
        self.assertEqual(self.post(self.family, "status", ticket=self.ft)["state"], "EXPIRED")

    def test_model_rejection(self):
        with patch("anban.assist.classify", return_value=None):
            self.post(self.family, "preview", 422, code=self.invite["code"], text="改系统设置")
        self.post(self.family, "preview", 422, code=self.invite["code"], text="请求", action="click")
        self.assertEqual(self.post(self.elder, "status", ticket=self.et)["state"], "WAIT")


    def test_screen_control_requires_elder_request(self):
        # 老人没发需求前：子女列表为空、无法启动；老人也不能替子女启动
        self.assertEqual(self.post(self.family, "screen_list")["items"], [])
        self.post(self.family, "screen_start", 410, requestId="nope")
        self.post(self.elder, "screen_start", 403, requestId="nope")
        # 老人发需求：协议、文本校验
        self.post(self.elder, "screen_request", 422, protocol="guide-v1", text="打开无线网络")
        self.post(self.elder, "screen_request", 422, protocol="screen-v1", text="   ")
        self.post(self.family, "screen_request", 403, protocol="screen-v1", text="打开无线网络")
        created = self.post(self.elder, "screen_request", protocol="screen-v1", text="打开无线网络")
        rid = created["requestId"]
        self.assertEqual(created["state"], "ELDER_REQUESTED")
        items = self.post(self.family, "screen_list")["items"]
        self.assertEqual([(i["requestId"], i["state"], i["text"]) for i in items], [(rid, "ELDER_REQUESTED", "打开无线网络")])
        # 只有子女启动后，老人端才能领取到任务
        self.assertEqual(self.post(self.elder, "screen_poll")["requestId"], None)
        self.assertEqual(self.post(self.family, "screen_start", requestId=rid)["state"], "STARTED")
        self.post(self.family, "screen_start", 409, requestId=rid)
        polled = self.post(self.elder, "screen_poll")
        self.assertEqual((polled["requestId"], polled["state"], polled["goal"]), (rid, "RUNNING", "打开无线网络"))
        self.assertEqual(self.post(self.elder, "screen_poll")["requestId"], None)
        self.assertEqual(self.post(self.family, "screen_status", requestId=rid)["state"], "RUNNING")
        self.assertEqual(self.post(self.elder, "screen_ack", requestId=rid, state="DONE", note="已打开无线网络设置")["state"], "DONE")
        status = self.post(self.family, "screen_status", requestId=rid)
        self.assertEqual((status["state"], status["note"]), ("DONE", "已打开无线网络设置"))
        self.post(self.elder, "screen_ack", 409, requestId=rid, state="DONE", note="again")
        self.post(self.elder, "screen_ack", 409, requestId=rid, state="BAD", note="")
        # 过期需求不可再启动
        rid2 = self.post(self.elder, "screen_request", protocol="screen-v1", text="打开蓝牙")["requestId"]
        self.server.httpd.assist.screen_requests[rid2]["expires"] -= 901
        self.post(self.family, "screen_start", 410, requestId=rid2)


if __name__ == "__main__":
    unittest.main()
