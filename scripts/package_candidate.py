"""Create reproducible source-only internal candidate, no Oracle driver or data."""
import argparse
import hashlib
import os
import stat
import tempfile
from pathlib import Path
from zipfile import ZipFile, ZipInfo

MAX_SOURCE_BYTES = 2_000_000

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
            if before.st_size > MAX_SOURCE_BYTES:
                raise ValueError("candidate source exceeds size limit")
            data = stream.read(MAX_SOURCE_BYTES + 1)
            after = os.fstat(stream.fileno())
            current = path.stat(follow_symlinks=False)
            if (len(data) > MAX_SOURCE_BYTES or len(data) != before.st_size or fingerprint(before) != fingerprint(after)
                    or fingerprint(after) != fingerprint(current) or path.resolve() != path):
                raise ValueError("candidate source changed during read")
            return data
    except OSError:
        raise ValueError("candidate source missing, unavailable or changed") from None


def source_identity(path):
    try:
        if path.resolve() != path:
            raise ValueError("candidate source missing or not regular")
        info = path.stat(follow_symlinks=False)
        if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1:
            raise ValueError("candidate source missing or not regular")
        return fingerprint(info)
    except OSError:
        raise ValueError("candidate source missing, unavailable or changed") from None


def build(output):
    output = Path(output)
    if os.path.lexists(output):
        raise FileExistsError(output)
    identities = {name: source_identity(ROOT / name) for name in FILES}
    entries = {name: read_source(ROOT / name) for name in FILES}

    def reconfirm():
        if any(source_identity(ROOT / name) != value for name, value in identities.items()):
            raise ValueError("candidate source changed during assembly")

    reconfirm()
    entries["SHA256SUMS"] = "".join(
        f"{hashlib.sha256(data).hexdigest()}  {name}\n" for name, data in sorted(entries.items())
    ).encode("utf-8")
    fd, temp_name = tempfile.mkstemp(prefix=".candidate-", suffix=".zip", dir=output.parent)
    temp = Path(temp_name)
    try:
        with os.fdopen(fd, "w+b") as stream:
            with ZipFile(stream, "w") as archive:
                for name, data in sorted(entries.items()):
                    info = ZipInfo(name, (1980, 1, 1, 0, 0, 0))
                    info.create_system = 3
                    info.external_attr = 0o100644 << 16
                    archive.writestr(info, data)
            stream.flush()
            os.fsync(stream.fileno())
        with ZipFile(temp) as archive:
            if archive.testzip() is not None or archive.namelist() != sorted(entries):
                raise ValueError("candidate archive validation failed")
        digest = hashlib.sha256(temp.read_bytes()).hexdigest()
        reconfirm()
        os.link(temp, output)
        return digest
    finally:
        temp.unlink(missing_ok=True)

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    print(build(parser.parse_args().output))
