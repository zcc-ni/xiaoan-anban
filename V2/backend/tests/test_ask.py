import json
import unittest
from unittest.mock import patch
from harness import ApiClient, RunningServer


class AskTest(unittest.TestCase):
    def setUp(self):
        self.server = RunningServer()
        self.server.__enter__()
        self.addCleanup(self.server.__exit__, None, None, None)
        self.client = ApiClient(self.server.port)
        self.elder, self.family = self.server.tokens

    def post(self, body, token=None, status=200):
        res = self.client.request("POST", "/api/v1/ask", token=token or self.elder, body=body)
        self.assertEqual(res.status, status, res.json)
        return res.json

    def test_search_and_location_are_passed_to_model(self):
        captured = {}

        def fake_model(messages, timeout=25.0):
            captured["system"] = messages[0]["content"]
            captured["user"] = json.loads(messages[1]["content"])
            return json.dumps({"answer": "青岛今天多云，1到5度。", "danger": False, "operate": False, "assist": False}, ensure_ascii=False)

        with patch("anban.ask.AnswerService._call_model", side_effect=fake_model), \
             patch("anban.ask.search_web", return_value=[{"title": "青岛天气", "snippet": "青岛今天多云 1~5 度"}]) as search, \
             patch("anban.ask.fetch_weather", return_value={"city": "青岛", "current_temp_c": "3", "condition": "多云"}) as weather:
            reply = self.post({"question": "今天天气怎么样", "city": "青岛"})
        self.assertTrue(reply["searched"])
        self.assertEqual(reply["city"], "")
        self.assertIn("青岛今天多云", reply["content"])
        self.assertEqual(captured["user"]["location"], "青岛")
        self.assertEqual(captured["user"]["today"], captured["user"]["today"])
        self.assertTrue(len(captured["user"]["today"]) == 10)
        self.assertEqual(captured["user"]["web_results"][0]["title"], "青岛天气")
        self.assertEqual(captured["user"]["weather"]["current_temp_c"], "3")
        self.assertEqual(captured["user"]["question"], "今天天气怎么样")
        query = search.call_args[0][0]
        self.assertIn("青岛", query)
        self.assertIn("天气", query)
        weather.assert_called_once_with("青岛")
        self.assertIn("web_results", captured["system"])

    def test_city_detected_from_question_and_returned_for_memory(self):
        captured = {}

        def fake_model(messages, timeout=25.0):
            captured["user"] = json.loads(messages[1]["content"])
            return json.dumps({"answer": "ok", "danger": False, "operate": False, "assist": False})

        with patch("anban.ask.AnswerService._call_model", side_effect=fake_model), \
             patch("anban.ask.search_web", return_value=[]) as search, \
             patch("anban.ask.fetch_weather", return_value={"city": "青岛", "current_temp_c": "3"}) as weather:
            reply = self.post({"question": "今天青岛天气怎么样"})
        self.assertEqual(reply["city"], "青岛")
        self.assertTrue(reply["searched"])
        self.assertEqual(captured["user"]["location"], "青岛")
        self.assertIn("青岛", search.call_args[0][0])
        weather.assert_called_once_with("青岛")

    def test_plain_question_skips_web_search(self):
        captured = {}

        def fake_model(messages, timeout=25.0):
            captured["user"] = json.loads(messages[1]["content"])
            return json.dumps({"answer": "等于4", "danger": False, "operate": False, "assist": False}, ensure_ascii=False)

        with patch("anban.ask.AnswerService._call_model", side_effect=fake_model), \
             patch("anban.ask.search_web", side_effect=AssertionError("should not search")) as search, \
             patch("anban.ask.fetch_weather", side_effect=AssertionError("should not fetch weather")):
            reply = self.post({"question": "二加二等于几"})
        self.assertFalse(reply["searched"])
        self.assertNotIn("web_results", captured["user"])
        self.assertNotIn("weather", captured["user"])
        self.assertFalse(search.called)

    def test_auth_and_validation(self):
        res = self.client.request("POST", "/api/v1/ask", body={"question": "你好"})
        self.assertEqual(res.status, 401)
        self.post({"question": "你好", "extra": 1}, status=422)
        self.post({"city": "青岛"}, status=422)
        self.post({"question": "   "}, status=422)
        self.post({"question": "你好", "city": "x" * 31}, status=422)
        self.post({"question": "你好"}, token="wrong", status=401)

    def test_alternative_weather_phrasings_use_search_and_location(self):
        captured = {}

        def fake_model(messages, timeout=25.0):
            captured["user"] = json.loads(messages[1]["content"])
            return json.dumps({"answer": "青岛今天很冷，最低零下3度。", "danger": False, "operate": False, "assist": False}, ensure_ascii=False)

        # 换句话问：没有“天气”二字、也没有城市名，靠位置记忆的 city 提示 + 关键词识别
        for q in ["今天冷不冷", "今天多少度", "出门要穿外套吗", "青岛今天冷吗"]:
            with patch("anban.ask.AnswerService._call_model", side_effect=fake_model), \
                 patch("anban.ask.search_web", return_value=[{"title": "青岛天气", "snippet": "今天很冷"}]) as search, \
                 patch("anban.ask.fetch_weather", return_value={"city": "青岛", "current_temp_c": "-1", "condition": "阴"}) as weather:
                reply = self.post({"question": q, "city": "青岛"})
            self.assertTrue(reply["searched"], q)
            self.assertEqual(captured["user"]["location"], "青岛")
            self.assertIn("青岛", search.call_args[0][0])
            self.assertTrue(len(search.call_args[0][0]) > len(q))
            weather.assert_called_once_with("青岛")

    def test_history_memory_and_followup_context_are_passed(self):
        captured = {}

        def fake_model(messages, timeout=25.0):
            captured["user"] = json.loads(messages[1]["content"])
            return json.dumps({"answer": "明天青岛也冷，最低零下4度。", "danger": False, "operate": False, "assist": False, "remember": ""}, ensure_ascii=False)

        history = [
            {"question": "今天天气怎么样", "answer": "青岛今天阴天，零下1度。"},
        ]
        with patch("anban.ask.AnswerService._call_model", side_effect=fake_model), \
             patch("anban.ask.search_web", return_value=[{"title": "青岛天气", "snippet": "明天更冷"}]) as search, \
             patch("anban.ask.fetch_weather", return_value={"city": "青岛", "current_temp_c": "-1"}) as weather:
            reply = self.post({
                "question": "那明天呢",
                "city": "青岛",
                "history": history,
                "memory": ["女儿叫小丽", "对青霉素过敏"],
                "related": [{"question": "我女儿叫什么", "answer": "你女儿叫小丽。"}],
            })
        self.assertTrue(reply["searched"])
        user = captured["user"]
        self.assertEqual(user["recent_conversation"][0]["question"], "今天天气怎么样")
        self.assertEqual(user["long_term_memory"], ["女儿叫小丽", "对青霉素过敏"])
        self.assertEqual(user["related_memory"][0]["question"], "我女儿叫什么")
        query = search.call_args[0][0]
        self.assertIn("天气", query)  # 追问“那明天呢”结合上一轮天气问题
        self.assertIn("明天", query)
        weather.assert_called_once_with("青岛")

    def test_memory_payload_validation(self):
        with patch("anban.ask.AnswerService._call_model", return_value=json.dumps({"answer": "ok", "danger": False, "operate": False, "assist": False})):
            self.post({"question": "你好", "memory": ["女儿叫小丽"]})
        self.post({"question": "你好", "memory": "not-a-list"}, status=422)
        self.post({"question": "你好", "memory": [123]}, status=422)
        self.post({"question": "你好", "history": [{"question": "x"}]}, status=422)
        self.post({"question": "你好", "history": [{"role": "user", "content": "x"}]}, status=422)
        self.post({"question": "你好", "unknown": []}, status=422)

    def test_city_helper_and_query_builder(self):
        from anban.ask import detect_city, needs_search, build_search_query
        self.assertTrue(needs_search("今天冷不冷"))
        self.assertTrue(needs_search("出门要穿外套吗"))
        self.assertTrue(needs_search("青岛今天多少度"))
        self.assertTrue(needs_search("今天有什么新闻"))
        self.assertFalse(needs_search("二加二等于几"))
        self.assertEqual(detect_city("今天青岛天气怎么样"), "青岛")
        self.assertEqual(detect_city("我在北京"), "北京")
        self.assertEqual(detect_city("今天天气怎么样"), "")
        self.assertTrue(needs_search("今天有什么新闻"))
        self.assertFalse(needs_search("二加二等于几"))
        q = build_search_query("今天天气怎么样", "青岛", "2026-12-19")
        self.assertEqual(q, "青岛 今天天气怎么样 2026-12-19")
        q2 = build_search_query("今天青岛天气怎么样", "", "2026-12-19")
        self.assertEqual(q2, "今天青岛天气怎么样 2026-12-19")


if __name__ == "__main__":
    unittest.main()
