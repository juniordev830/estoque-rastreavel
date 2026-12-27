"""Create reproducible source-only internal candidate, no Oracle driver or data."""
import argparse
import hashlib
import os
import stat
from pathlib import Path
from zipfile import ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
FILES = (
    "README.md", "pom.xml", "docs/CANDIDATO.md", "docs/ENGENHARIA_REVERSA.md",
    "docs/GUIA_DE_VALIDACAO.md", "docs/specs/001-snapshot-oracle.md",
    "docs/specs/002-prever-separacao-fefo.md", "docs/specs/003-confirmar-plano-fefo.md",
    "examples/PrimeiroEstoque.java", "examples/MedirRelatorios.java",
    "src/main/resources/oracle/snapshot-posicao.sql",
    *(f"src/main/java/br/junior/estoque/{module}.java" for module in (
        "CatalogoProdutos", "EstoqueLocalizado", "EstoqueService", "LotesValidade",
        "Movimentacao", "RelatoriosEstoque", "SnapshotPosicaoOracle")),
)

def fingerprint(info):
    return (info.st_dev, info.st_ino, info.st_mode, info.st_nlink,
            info.st_size, info.st_mtime_ns, info.st_ctime_ns)


def read_source(path):
    # Reject nonregular files and aliases before reading; on platforms with
    # O_NONBLOCK/O_NOFOLLOW, a replaced special file cannot block open.
    if path.resolve() != path:
        raise ValueError("candidate source missing or not regular")
    try:
        original = path.stat(follow_symlinks=False)
        if not stat.S_ISREG(original.st_mode) or original.st_nlink != 1:
            raise ValueError("candidate source missing or not regular")
        flags = os.O_RDONLY | getattr(os, "O_NONBLOCK", 0) | getattr(os, "O_NOFOLLOW", 0)
        flags |= getattr(os, "O_BINARY", 0)
        with os.fdopen(os.open(path, flags), "rb") as stream:
            before = os.fstat(stream.fileno())
            if fingerprint(before) != fingerprint(original):
                raise ValueError("candidate source changed during read")
            data = stream.read()
            after = os.fstat(stream.fileno())
            current = path.stat(follow_symlinks=False)
            if (len(data) != before.st_size or fingerprint(before) != fingerprint(after)
                    or fingerprint(after) != fingerprint(current) or path.resolve() != path):
                raise ValueError("candidate source changed during read")
            return data
    except OSError:
        raise ValueError("candidate source missing, unavailable or changed") from None


def build(output):
    entries = {}
    for name in FILES:
        path = ROOT / name
        entries[name] = read_source(path)
    entries["SHA256SUMS"] = "".join(
        f"{hashlib.sha256(data).hexdigest()}  {name}\n" for name, data in sorted(entries.items())
    ).encode("utf-8")
    with ZipFile(output, "x") as archive:
        for name, data in sorted(entries.items()):
            info = ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            archive.writestr(info, data)
    return hashlib.sha256(output.read_bytes()).hexdigest()

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    print(build(parser.parse_args().output))
