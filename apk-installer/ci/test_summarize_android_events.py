#!/usr/bin/env python3
import unittest
from summarize_android_events import summarize, MAX_BYTES

class EventTests(unittest.TestCase):
    def test_known_anr_crash(self):
        s = summarize(b"I/am_anr (  401): [0,823,com.android.systemui,0,hidden reason]\n"
                      b"W/am_crash( 401): [0,824,com.goreecloud.apkinstaller,0,exception,private,path,1]\n")
        self.assertEqual(s["counts"], {"am_anr:system-ui":1,"am_crash:installer":1})
    def test_unknown_not_logged(self):
        s = summarize(b"I/am_anr(401): [0,823,private.example.app,0,private reason]\n")
        self.assertEqual(s["counts"], {"am_anr:other":1})
        self.assertNotIn("private", repr(s))
    def test_no_prefix_match(self):
        self.assertEqual(summarize(b"I/am_anr(1): [0,2,com.android.systemui.other,0,x]\n")["counts"], {"am_anr:other":1})
    def test_malformed(self):
        s = summarize(b"I/am_anr(1): [invalid]\nI/am_crash(1): [0,x,android,0,y]\n")
        self.assertEqual(s["unparsed"],2)
        self.assertEqual(s["counts"],{})
    def test_ignores_other_tags_and_payload(self):
        s = summarize(b"I/other(1): [0,1,android,0,am_anr]\nI/am_anr(1): [0,2,android,0,com.goreecloud.apkinstaller]\n")
        self.assertEqual(s["counts"],{"am_anr:android":1})
    def test_aggregate(self):
        line = b"I/am_anr(1): [0,2,android,0,x]\n"
        self.assertEqual(summarize(line * 3)["counts"],{"am_anr:android":3})
    def test_signed_flags(self):
        self.assertEqual(summarize(b"I/am_anr ( 123): [0,456,com.android.systemui,-2147483648,reason]\n")["counts"], {"am_anr:system-ui":1})
    def test_empty_is_not_clearance(self):
        self.assertEqual(summarize(b""), {"status":"observed","counts":{},"unparsed":0})
    def test_bounds(self):
        self.assertEqual(summarize(b"x" * (MAX_BYTES+1))["status"],"bounded-input-exceeded")
        self.assertEqual(summarize(b"\n"*2001)["status"],"bounded-input-exceeded")

if __name__ == "__main__":
    unittest.main(verbosity=2)
