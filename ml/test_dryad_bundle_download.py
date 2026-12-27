import hashlib
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from ml.esca import fetch_remote_datasets as fetch


class FakeResponse:
    def __init__(self, payload=None, chunks=()):
        self.payload = payload
        self.chunks = chunks

    def raise_for_status(self):
        return None

    def json(self):
        return self.payload

    def iter_content(self, chunk_size):
        yield from self.chunks

    def __enter__(self):
        return self

    def __exit__(self, *_args):
        return False


class DryadBundleDownloadTest(unittest.TestCase):
    def _metadata_responses(self, payload):
        return [
            FakeResponse({"_links": {"stash:version": {"href": "/api/v2/versions/1"}}}),
            FakeResponse({
                "versionNumber": 1,
                "_links": {"stash:files": {"href": "/api/v2/versions/1/files"}},
            }),
            FakeResponse({
                "_embedded": {"stash:files": [{
                    "path": "example.csv",
                    "size": len(payload),
                    "digest": hashlib.md5(payload).hexdigest(),
                    "digestType": "md5",
                    "_links": {"stash:download": {"href": "/api/v2/files/9/download"}},
                }]},
            }),
        ]

    def test_missing_token_fails_after_public_metadata_lookup(self):
        payload = b"species,survival\nQuercus alba,1\n"
        responses = self._metadata_responses(payload)
        with tempfile.TemporaryDirectory() as tmp:
            with (
                patch.object(fetch, "ensure_directories"),
                patch.object(fetch, "REMOTE_CACHE_DIR", Path(tmp)),
                patch.object(fetch, "DRYAD_RECORDS", {
                    "test": {"doi": "10.5061/dryad.test", "version_number": 1, "files": ["example.csv"]},
                }),
                patch.dict(os.environ, {"DRYAD_API_TOKEN": ""}),
                patch.object(fetch.requests, "get", side_effect=responses) as get,
            ):
                with self.assertRaisesRegex(RuntimeError, "DRYAD_API_TOKEN"):
                    fetch.download_dryad_bundle("test")
                self.assertEqual(get.call_count, 3)

    def test_download_checks_metadata_digest_before_promoting_file(self):
        payload = b"species,survival\nQuercus alba,1\n"
        responses = self._metadata_responses(payload)
        responses.append(FakeResponse(chunks=[payload[:10], payload[10:]]))
        with tempfile.TemporaryDirectory() as tmp:
            with (
                patch.object(fetch, "ensure_directories"),
                patch.object(fetch, "REMOTE_CACHE_DIR", Path(tmp)),
                patch.object(fetch, "DRYAD_RECORDS", {
                    "test": {"doi": "10.5061/dryad.test", "version_number": 1, "files": ["example.csv"]},
                }),
                patch.dict(os.environ, {"DRYAD_API_TOKEN": "test-token"}),
                patch.object(fetch.requests, "get", side_effect=responses) as get,
            ):
                paths = fetch.download_dryad_bundle("test")
            self.assertEqual(paths["example.csv"].read_bytes(), payload)
            self.assertFalse(paths["example.csv"].with_name("example.csv.part").exists())
            self.assertEqual(get.call_args.kwargs["headers"]["Authorization"], "Bearer test-token")

    def test_download_rejects_external_link_before_sending_token(self):
        payload = b"species,survival\nQuercus alba,1\n"
        responses = self._metadata_responses(payload)
        responses[2].payload["_embedded"]["stash:files"][0]["_links"]["stash:download"]["href"] = (
            "https://example.org/collect"
        )
        with tempfile.TemporaryDirectory() as tmp:
            with (
                patch.object(fetch, "ensure_directories"),
                patch.object(fetch, "REMOTE_CACHE_DIR", Path(tmp)),
                patch.object(fetch, "DRYAD_RECORDS", {
                    "test": {"doi": "10.5061/dryad.test", "version_number": 1, "files": ["example.csv"]},
                }),
                patch.dict(os.environ, {"DRYAD_API_TOKEN": "test-token"}),
                patch.object(fetch.requests, "get", side_effect=responses) as get,
            ):
                with self.assertRaisesRegex(RuntimeError, "outside its HTTPS domain"):
                    fetch.download_dryad_bundle("test")
                self.assertEqual(get.call_count, 3)


if __name__ == "__main__":
    unittest.main()
