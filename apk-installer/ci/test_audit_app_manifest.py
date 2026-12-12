#!/usr/bin/env python3
import unittest
import xml.etree.ElementTree as ET
from audit_app_manifest import A, EXPECTED, INTERNAL, PACKAGE, inspect

def fixture():
    root = ET.Element("manifest", package=PACKAGE)
    for name in ("android.permission.REQUEST_INSTALL_PACKAGES", INTERNAL):
        ET.SubElement(root, "uses-permission", {A+"name": name})
    ET.SubElement(root, "permission", {A+"name": INTERNAL, A+"protectionLevel": "0x2"})
    q = ET.SubElement(root, "queries")
    for cat in ("LAUNCHER", "INFO"):
        i = ET.SubElement(q, "intent")
        ET.SubElement(i, "action", {A+"name": "android.intent.action.MAIN"})
        ET.SubElement(i, "category", {A+"name": "android.intent.category."+cat})
    app = ET.SubElement(root, "application", {A+"debuggable":"true", A+"allowBackup":"false"})
    for (tag, name), (exported, permission) in EXPECTED.items():
        attrs = {A+"name": name, A+"exported": exported}
        if permission: attrs[A+"permission"] = permission
        if tag == "provider":
            fixture_provider = name == "androidx.core.content.FileProvider"
            attrs[A+"authorities"] = PACKAGE + (".test-fixture" if fixture_provider else ".androidx-startup")
            if fixture_provider: attrs[A+"grantUriPermissions"] = "true"
        ET.SubElement(app, tag, attrs)
    return root

class ContractTest(unittest.TestCase):
    def reject(self, change):
        root = fixture()
        change(root)
        with self.assertRaises(ValueError): inspect(ET.tostring(root))
    def test_baseline(self):
        self.assertEqual(inspect(ET.tostring(fixture())), {"permissions":2,"components":6,"visibility_queries":2})
    def test_network(self):
        self.reject(lambda r: ET.SubElement(r, "uses-permission", {A+"name":"android.permission.INTERNET"}))
    def test_broad_visibility(self):
        self.reject(lambda r: ET.SubElement(r, "uses-permission-sdk-23", {A+"name":"android.permission.QUERY_ALL_PACKAGES"}))
    def test_query_package(self):
        self.reject(lambda r: ET.SubElement(r.find("queries"), "package", {A+"name":"com.example.other"}))
    def test_unprotected_receiver(self):
        self.reject(lambda r: r.find("application/receiver[@"+A+"name='androidx.profileinstaller.ProfileInstallReceiver']").attrib.pop(A+"permission"))
    def test_exported_provider(self):
        self.reject(lambda r: r.find("application/provider").set(A+"exported","true"))
    def test_service_added(self):
        self.reject(lambda r: ET.SubElement(r.find("application"),"service",{A+"name":"Unexpected",A+"exported":"false"}))
    def test_internal_permission(self):
        self.reject(lambda r: r.find("permission").set(A+"protectionLevel","normal"))
    def test_backup(self):
        self.reject(lambda r: r.find("application").set(A+"allowBackup","true"))
    def test_missing_exported(self):
        self.reject(lambda r: r.find("application/activity").attrib.pop(A+"exported"))
    def test_provider_authority(self):
        self.reject(lambda r: r.find("application/provider").set(A+"authorities","com.example.other"))
    def test_provider_grants(self):
        self.reject(lambda r: r.find("application/provider").set(A+"grantUriPermissions", "true"))
    def test_conditional_permission(self):
        self.reject(lambda r: r.find("uses-permission").set(A+"maxSdkVersion", "28"))
    def test_shared_uid(self):
        self.reject(lambda r: r.set(A+"sharedUserId", "com.example.shared"))
    def test_duplicate_component(self):
        self.reject(lambda r: r.find("application").append(r.find("application/activity")))
    def test_document_type(self):
        with self.assertRaises(ValueError): inspect(b"<!DOCTYPE manifest><manifest/>")

if __name__ == "__main__":
    unittest.main(verbosity=2)
