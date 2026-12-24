"""Validate two identical packages and consume the extracted library offline."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from zipfile import ZipFile
from package_candidate import FILES, build

class CandidateTest(unittest.TestCase):
    def test_candidate(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            a, b = root / "a.zip", root / "b.zip"
            digest = build(a)
            self.assertEqual(digest, build(b))
            self.assertEqual(a.read_bytes(), b.read_bytes())
            with self.assertRaises(FileExistsError):
                build(a)
            clean = root / "clean"
            with ZipFile(a) as archive:
                self.assertIsNone(archive.testzip())
                self.assertEqual(set(archive.namelist()), set(FILES) | {"SHA256SUMS"})
                for line in archive.read("SHA256SUMS").decode().splitlines():
                    expected, name = line.split("  ", 1)
                    self.assertEqual(expected, hashlib.sha256(archive.read(name)).hexdigest())
                archive.extractall(clean)
            jdk = os.environ.get("JAVA_HOME")
            javac = str(Path(jdk) / "bin/javac") if jdk else "javac"
            java = str(Path(jdk) / "bin/java") if jdk else "java"
            classes = clean / "classes"
            classes.mkdir()
            subprocess.run([javac, "--release", "17", "-encoding", "UTF-8", "-d", str(classes),
                            *map(str, sorted((clean / "src/main/java").rglob("*.java")))], check=True, cwd=clean)
            result = subprocess.check_output([java, "--class-path", str(classes), "examples/PrimeiroEstoque.java"],
                                             cwd=clean, text=True)
            self.assertIn('"MOUSE-01";"Mouse USB";"DEP";10;0;10;', result)
            self.assertIn('"MOUSE-01";"Mouse USB";"LOJA";3;0;3;', result)
            subprocess.run([java, "--class-path", str(classes), "examples/MedirRelatorios.java"], cwd=clean, check=True)
            print(f"Candidato interno 2x: {a.stat().st_size} bytes SHA256 {digest}")

if __name__ == "__main__":
    unittest.main()
