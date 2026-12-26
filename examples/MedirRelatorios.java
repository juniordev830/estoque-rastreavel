import br.junior.estoque.*;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Locale;

/** Medição local com dados fictícios, sem acesso a banco. */
public class MedirRelatorios {
    public static void main(String[] args) {
        for (int count : new int[]{100, 1000, 5000}) {
            var catalogo = new CatalogoProdutos();
            var estoque = new EstoqueLocalizado(catalogo);
            estoque.cadastrarLocal("L", "Depósito fictício");
            for (int i = 0; i < count; i++) {
                String sku = "ITEM-" + i;
                catalogo.cadastrarProduto(sku, "Produto fictício", "Teste",
                        CatalogoProdutos.Unidade.UNIDADE, 5, 20, BigDecimal.ONE);
                estoque.receber(sku, "L", 4, "Entrada fictícia");
            }
            var rel = new RelatoriosEstoque(catalogo, estoque);
            double[] times = new double[5];
            for (int trial = -1; trial < times.length; trial++) {
                long start = System.nanoTime();
                var resumo = rel.resumo();
                var produtos = rel.resumoPorProduto();
                var csv = rel.exportarPosicoesCsv();
                var reposicao = rel.sugestoesReposicao();
                if (resumo.unidadesFisicas() != 4L * count ||
                        csv.lines().count() != count + 1L || reposicao.size() != count
                        || produtos.size() != count || produtos.stream().anyMatch(p -> p.disponivel() != 4))
                    throw new AssertionError("Relatório incompleto");
                if (trial >= 0) times[trial] = (System.nanoTime() - start) / 1e6;
            }
            Arrays.sort(times);
            System.out.printf(Locale.ROOT, "%d SKUs: mediana %.2f ms (resumo, por SKU, CSV, reposição)%n", count, times[2]);
        }
    }
}
