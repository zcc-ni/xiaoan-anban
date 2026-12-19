import unittest
from harness import ApiClient, RunningServer


class LocalFamilyTest(unittest.TestCase):
    def test_local_only(self):
        with RunningServer() as server:
            client = ApiClient(server.port)
            headers = {"X-Xiaoan-Demo": "family"}
            url = "/api/v1/inbox"
            marker = 'data-local-family="yes"'
            self.assertNotIn(marker, client.request("GET", "/family/").text)
            self.assertEqual(401, client.request("GET", url, headers=headers).status)
            server.httpd.local_family_demo = True
            self.assertIn(marker, client.request("GET", "/family/").text)
            self.assertEqual(200, client.request("GET", url, headers=headers).status)
            self.assertEqual(401, client.request("GET", url).status)
            for bad in [{"Host": "other.example"}, {"Origin": "http://other.example"},
                        {"Sec-Fetch-Site": "cross-site"}, {"X-Xiaoan-Demo": "elder"},
                        {"Authorization": "Bearer wrong"}]:
                self.assertEqual(401, client.request("GET", url, headers=headers | bad).status)
            for op in ["invite", "accept", "result"]:
                res = client.request("POST", "/api/v1/assist/" + op, headers=headers, body={})
                self.assertEqual(403, res.status)


if __name__ == "__main__":
    unittest.main()
