import br.junior.estoque.*;
import java.math.BigDecimal;

public class PrimeiroEstoque {
    public static void main(String[] args) {
        var catalogo = new CatalogoProdutos();
        catalogo.cadastrarProduto("MOUSE-01", "Mouse USB", "Periféricos",
                CatalogoProdutos.Unidade.UNIDADE, 5, 20, new BigDecimal("35.90"));

        var estoque = new EstoqueLocalizado(catalogo);
        estoque.cadastrarLocal("DEP", "Depósito principal");
        estoque.cadastrarLocal("LOJA", "Ponto de venda");
        estoque.receber("MOUSE-01", "DEP", 15, "NF-100");
        estoque.transferir("MOUSE-01", "DEP", "LOJA", 5, "TR-10");

        var reserva = estoque.reservar("MOUSE-01", "LOJA", 2, "PED-001");
        estoque.atenderReserva(reserva.id());

        var relatorios = new RelatoriosEstoque(catalogo, estoque);
        System.out.print(relatorios.exportarPosicoesCsv());
    }
}
