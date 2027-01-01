"""Validate two identical packages and consume the extracted library offline."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile
import package_candidate
from package_candidate import FILES, build

class CandidateTest(unittest.TestCase):
    def test_candidate_refuses_linked_or_changed_source(self):
        # Use a separate fictitious input tree; never touch the actual sources.
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            source = root / "ficticio.java"
            private = root / "outro.txt"
            private.write_bytes(b"fixture privately held")
            os.link(private, source)
            with patch.object(package_candidate, "ROOT", root), patch.object(package_candidate, "FILES", (source.name,)):
                with self.assertRaises(ValueError):
                    build(root / "hardlink.zip")
                self.assertFalse((root / "hardlink.zip").exists())
                self.assertEqual(private.read_bytes(), b"fixture privately held")
                source.unlink()
                source.write_bytes(b"source fixture")
                real_fstat = os.fstat
                changed = False

                def mutate_after_open(fd):
                    nonlocal changed
                    info = real_fstat(fd)
                    if not changed:
                        changed = True
                        with source.open("ab") as stream:
                            stream.write(b" changed")
                    return info

                with patch.object(package_candidate.os, "fstat", side_effect=mutate_after_open):
                    with self.assertRaises(ValueError):
                        build(root / "changed.zip")
                self.assertTrue(changed)
                self.assertFalse((root / "changed.zip").exists())
                self.assertEqual(source.read_bytes(), b"source fixture changed")
                build(root / "stable.zip")
                with ZipFile(root / "stable.zip") as archive:
                    self.assertEqual(archive.read(source.name), b"source fixture changed")

    @unittest.skipUnless(os.name == "posix", "POSIX path replacement and FIFO")
    def test_candidate_refuses_path_substitution_and_special_files(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            source = root / "source.java"
            original = root / "original.txt"
            original.write_bytes(b"synthetic original")
            source.symlink_to(original)
            with patch.object(package_candidate, "ROOT", root), patch.object(package_candidate, "FILES", (source.name,)):
                with self.assertRaises(ValueError):
                    build(root / "symlink.zip")
                source.unlink()
                os.mkfifo(source)
                with self.assertRaises(ValueError):
                    build(root / "fifo.zip")
                source.unlink()
                source.write_bytes(b"synthetic source")
                real_fstat = os.fstat
                changed = False

                def substitute_after_open(fd):
                    nonlocal changed
                    info = real_fstat(fd)
                    if not changed:
                        changed = True
                        os.replace(original, source)
                    return info

                with patch.object(package_candidate.os, "fstat", side_effect=substitute_after_open):
                    with self.assertRaises(ValueError):
                        build(root / "substitution.zip")
                self.assertTrue(changed)
                self.assertEqual(source.read_bytes(), b"synthetic original")
                self.assertEqual(list(root.glob("*.zip")), [])

    def test_candidate_rejects_large_or_changed_earlier_member(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            a, b = root / "a.java", root / "b.java"
            a.write_bytes(b"x" * 2_000_001)
            b.write_bytes(b"b")
            with patch.object(package_candidate, "ROOT", root), patch.object(package_candidate, "FILES", (a.name, b.name)):
                with self.assertRaises(ValueError):
                    build(root / "large.zip")
                self.assertFalse((root / "large.zip").exists())
                a.write_bytes(b"x" * 2_000_000)
                build(root / "exact.zip")
                a.write_bytes(b"a")
                original = package_candidate.read_source

                def changed(path):
                    data = original(path)
                    if path == b:
                        a.write_bytes(b"changed")
                    return data

                with patch.object(package_candidate, "read_source", side_effect=changed):
                    with self.assertRaises(ValueError):
                        build(root / "changed.zip")
                self.assertFalse((root / "changed.zip").exists())

    def test_candidate_preserves_destination_on_write_failure(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "a.java").write_bytes(b"synthetic source")
            output = root / "candidate.zip"
            with patch.object(package_candidate, "ROOT", root), patch.object(package_candidate, "FILES", ("a.java",)):
                with patch.object(ZipFile, "writestr", side_effect=OSError("simulated storage failure")):
                    with self.assertRaises(OSError):
                        build(output)
                self.assertFalse(output.exists())
                self.assertEqual(sorted(p.name for p in root.iterdir()), ["a.java"])
                output.write_bytes(b"previous")
                with self.assertRaises(FileExistsError):
                    build(output)
                self.assertEqual(output.read_bytes(), b"previous")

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
            # Exercise the new opt-in audit contract using the extracted library only.
            probe = root / "TrilhaReserva.java"
            probe.write_text("""import br.junior.estoque.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.concurrent.atomic.AtomicReference;
public class TrilhaReserva {
    public static void main(String[] args) {
        var catalogo = new CatalogoProdutos();
        catalogo.cadastrarProduto("A", "Item ficticio", "Teste",
            CatalogoProdutos.Unidade.UNIDADE, 1, 10, BigDecimal.ONE);
        try {
            catalogo.cadastrarProduto("ß".repeat(26), "Item ficticio", "Teste",
                CatalogoProdutos.Unidade.UNIDADE, 1, 10, BigDecimal.ONE);
            throw new AssertionError("Codigo normalizado acima do limite foi aceito");
        } catch (IllegalArgumentException esperado) { }
        if (catalogo.listarProdutos(null, null, null).size() != 1
            || catalogo.auditoria().size() != 1)
            throw new AssertionError("Codigo invalido alterou catalogo");
        for (boolean termo : new boolean[]{true, false}) {
            String filtro = "" + (char) 0;
            try {
                catalogo.listarProdutos(termo ? filtro : null, termo ? null : filtro, null);
                throw new AssertionError("Filtro malformado ampliou consulta");
            } catch (IllegalArgumentException esperado) { }
        }
        if (catalogo.listarProdutos("  item ", "teste", null).size() != 1
            || catalogo.listarProdutos("", "  ", null).size() != 1
            || catalogo.auditoria().size() != 1)
            throw new AssertionError("Consulta valida ou auditoria inconsistente");
        var estoque = new EstoqueLocalizado(catalogo);
        estoque.cadastrarLocal("DEP", "Deposito");
        estoque.receber("A", "DEP", 6, "NF");
        try {
            estoque.receber("A", "DEP", 1, "NF" + (char) 0x0085);
            throw new AssertionError("Controle aceito");
        } catch (IllegalArgumentException esperado) { }
        if (estoque.consultar("A", "DEP").quantidadeFisica() != 6
            || estoque.historico(null, null).size() != 1)
            throw new AssertionError("Texto invalido alterou estoque");
        try {
            estoque.receber("A", "DEP", 1, "Ficticio" + (char) 0x202E);
            throw new AssertionError("Controle bidirecional aceito");
        } catch (IllegalArgumentException esperado) { }
        if (estoque.consultar("A", "DEP").quantidadeFisica() != 6
            || estoque.historico(null, null).size() != 1)
            throw new AssertionError("Controle bidirecional alterou estoque");
        var a = estoque.reservar("A", "DEP", 2, "PED");
        var b = estoque.reservar("A", "DEP", 2, "PED");
        estoque.cancelarReserva(b.id());
        estoque.atenderReserva(a.id());
        var report = new RelatoriosEstoque(catalogo, estoque);
        var protegido = new CatalogoProdutos();
        String texto = "\u200B=1+2";
        protegido.cadastrarProduto("F", texto, "Teste",
            CatalogoProdutos.Unidade.UNIDADE, 2, 10, BigDecimal.ONE);
        var ficticio = new EstoqueLocalizado(protegido);
        ficticio.cadastrarLocal("DEP", "Ficticio");
        ficticio.receber("F", "DEP", 1, texto);
        var csv = new RelatoriosEstoque(protegido, ficticio);
        if (!csv.exportarPosicoesCsv().contains("'" + texto)
            || !csv.exportarReposicaoCsv().contains("'" + texto)
            || !csv.exportarEventosCsv().contains("'" + texto)
            || !protegido.obterProduto("F").nome().equals(texto)
            || !ficticio.historico("F", "DEP").get(0).referencia().equals(texto))
            throw new AssertionError("Protecao CSV ou dados originais incorretos");
        try {
            new RelatoriosEstoque(new CatalogoProdutos(), estoque);
            throw new AssertionError("Catalogo diferente foi aceito");
        } catch (IllegalArgumentException esperado) { }
        var porProduto = report.resumoPorProduto();
        if (!porProduto.equals(java.util.List.of(new RelatoriosEstoque.ResumoProduto(
                "A", CatalogoProdutos.Unidade.UNIDADE, true, 4, 0, 4))))
            throw new AssertionError("Quantidades agregadas por SKU incorretas");
        if (!report.exportarResumoPorUnidadeCsv().equals(
                "unidade;produtos;ativos;fisico;reservado;disponivel\\nUNIDADE;1;1;4;0;4\\n"))
            throw new AssertionError("Resumo por unidade incorreto");
        if (!report.exportarReposicaoPorUnidadeCsv().equals("unidade;produtos;sugerido\\n"))
            throw new AssertionError("Reposicao por unidade vazia incorreta");
        var catalogoReposicao = new CatalogoProdutos();
        catalogoReposicao.cadastrarProduto("R", "Ficticio", "Teste",
            CatalogoProdutos.Unidade.LITRO, 1, 10, BigDecimal.ONE);
        var estoqueReposicao = new EstoqueLocalizado(catalogoReposicao);
        var relatorioReposicao = new RelatoriosEstoque(catalogoReposicao, estoqueReposicao);
        if (!relatorioReposicao.exportarReposicaoPorUnidadeCsv().equals(
                "unidade;produtos;sugerido\\nLITRO;1;10\\n")
                || !estoqueReposicao.historico(null, null).isEmpty())
            throw new AssertionError("Reposicao agregada incorreta");
        var counts = report.exportarContagemEventosCsv(Instant.MIN, Instant.MAX);
        if (!counts.equals("tipo;eventos\\nENTRADA;1\\nSAIDA;0\\nTRANSFERENCIA_ORIGEM;0\\n"
                + "TRANSFERENCIA_DESTINO;0\\nRESERVA;2\\nATENDIMENTO;1\\nCANCELAMENTO;1\\nAJUSTE;0\\n"))
            throw new AssertionError("Contagem privada de eventos incorreta");
        if (!report.exportarResumoReservasCsv(Instant.MAX).equals(
                "estado;reservas\\nATIVA;0\\nATENDIDA;1\\nCANCELADA;1\\n")
                || report.resumoReservasEm(Instant.MIN).ativas() != 0)
            throw new AssertionError("Resumo historico incorreto");
        var resumo = report.resumo();
        if (resumo.unidadesFisicas() != 4 || resumo.reservasAtivas() != 0
            || resumo.unidadesReservadas() != 0)
            throw new AssertionError("Resumo inconsistente apos finalizar reservas");
        var trace = report.exportarEventosRastreaveisCsv().lines().toList();
        var legacy = report.exportarEventosCsv().lines().toList();
        if (!trace.get(0).equals(legacy.get(0) + ";reserva_id")
            || !trace.get(4).equals(legacy.get(4) + ";" + b.id())
            || !trace.get(5).equals(legacy.get(5) + ";" + a.id())
            || estoque.historicoReserva(a.id()).size() != 2
            || estoque.historicoReserva(b.id()).size() != 2)
            throw new AssertionError("Trilha de reserva incorreta");
        var instante = new AtomicReference<>(Instant.parse("2026-12-25T12:00:00Z"));
        var relogio = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zona) { return Clock.fixed(instante.get(), zona); }
            public Instant instant() { return instante.get(); }
        };
        var lotes = new LotesValidade(catalogo, relogio);
        var lote = lotes.receber("A", "LOTE", LocalDate.of(2026, 12, 25), 2);
        instante.set(lote.recebidoEm().minusNanos(1));
        if (!lotes.vencendoEm(0).isEmpty() || lotes.saldoTotal("A") != 2)
            throw new AssertionError("Alerta antes do recebimento");
        instante.set(lote.recebidoEm());
        if (!lotes.vencendoEm(0).equals(java.util.List.of(lote)))
            throw new AssertionError("Alerta ausente apos o recebimento");
    }
}
""", encoding="utf-8")
            subprocess.run([java, "--class-path", str(classes), str(probe)], cwd=clean, check=True)
            subprocess.run([java, "--class-path", str(classes), "examples/MedirRelatorios.java"], cwd=clean, check=True)
            print(f"Candidato interno 2x: {a.stat().st_size} bytes SHA256 {digest}")

if __name__ == "__main__":
    unittest.main()
