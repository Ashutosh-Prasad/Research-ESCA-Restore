import hashlib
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


class ZenodoBundleDownloadTest(unittest.TestCase):
    def _record(self, payload):
        return {
            "files": [{
                "key": "example.csv",
                "size": len(payload),
                "checksum": f"md5:{hashlib.md5(payload).hexdigest()}",
            }],
        }

    def _run_download(self, tempdir, payload, received, expected_calls=2):
        with (
            patch.object(fetch, "ensure_directories"),
            patch.object(fetch, "REMOTE_CACHE_DIR", Path(tempdir)),
            patch.object(fetch, "ZENODO_RECORDS", {
                "test": {"record_id": "123", "files": ["example.csv"]},
            }),
            patch.object(fetch.requests, "get", side_effect=[
                FakeResponse(self._record(payload)),
                FakeResponse(chunks=[received]),
            ]) as get,
        ):
            result = fetch.download_zenodo_bundle("test")
            self.assertEqual(get.call_count, expected_calls)
            return result

    def test_download_verifies_checksum_before_promotion(self):
        payload = b"species,survival\nQuercus alba,1\n"
        with tempfile.TemporaryDirectory() as tmp:
            result = self._run_download(tmp, payload, payload)
            self.assertEqual(result["example.csv"].read_bytes(), payload)
            self.assertFalse(result["example.csv"].with_name("example.csv.part").exists())

    def test_corrupt_download_is_rejected_and_partial_removed(self):
        payload = b"species,survival\nQuercus alba,1\n"
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaisesRegex(RuntimeError, "checksum verification"):
                self._run_download(tmp, payload, payload + b"corrupt")
            self.assertFalse((Path(tmp) / "test" / "example.csv").exists())
            self.assertFalse((Path(tmp) / "test" / "example.csv.part").exists())


if __name__ == "__main__":
    unittest.main()
