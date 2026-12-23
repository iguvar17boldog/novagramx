import copy
import unittest
from research_import import stage
class ReviewTests(unittest.TestCase):
    def setUp(self):
        self.row={"source_type":"telegram_channel_excerpt","channel_id":"123","message_id":42,
                  "published_at_unix":1000,"channel_title":"Source","excerpt":"AI investment",
                  "watch_match":False,"verification":"unverified_source_excerpt","topic_hints":{"capital_finance":["investment"]}}
        self.capture={"schema":"kvarta.research.capture.v2","scope":"current_filtered_preview","complete":False,
                      "generated_at_unix":2000,"signals":[self.row]}
    def test_review(self):
        result=stage(self.capture)
        self.assertFalse(result["registry_modified"])
        self.assertEqual(result["entries"][0]["source_alias"],"telegram:123:42")
        self.assertEqual(result["entries"][0]["evidence_status"],"unverified")
    def test_registry(self):
        registry={"entries":[{"id":"E01","aliases":["telegram:123:42"]}]}
        saved=copy.deepcopy(registry)
        self.assertEqual(stage(self.capture,registry)["entries"],[])
        self.assertEqual(registry,saved)
    def test_duplicate(self):
        self.capture["signals"].append(copy.deepcopy(self.row))
        self.assertEqual(len(stage(self.capture)["duplicate_aliases"]),1)
    def test_conflict(self):
        self.capture["signals"].append(dict(self.row,excerpt="different"))
        with self.assertRaises(ValueError): stage(self.capture)
    def test_limits(self):
        for field,value in [("excerpt","x"*501),("message_id",True),("channel_id","0"),
                            ("verification","verified"),("topic_hints",{"fake":["term"]}),
                            ("published_at_unix",-1)]:
            with self.subTest(field=field):
                c=copy.deepcopy(self.capture);c["signals"][0][field]=value
                with self.assertRaises(ValueError): stage(c)
    def test_scope(self):
        self.capture["complete"]=True
        with self.assertRaises(ValueError): stage(self.capture)
    def test_count(self):
        self.capture["signals"]*=51
        with self.assertRaises(ValueError): stage(self.capture)
