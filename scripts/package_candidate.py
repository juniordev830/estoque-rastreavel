"""Create reproducible source-only internal candidate, no Oracle driver or data."""
import argparse
import hashlib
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

def build(output):
    entries = {}
    for name in FILES:
        path = ROOT / name
        if not path.is_file() or path.resolve() != path:
            raise ValueError("candidate source missing or not regular")
        entries[name] = path.read_bytes()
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
