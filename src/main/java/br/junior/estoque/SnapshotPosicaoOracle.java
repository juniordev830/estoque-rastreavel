package br.junior.estoque;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Adaptador optativo: o chamador fornece a conexão e controla a transação. */
public final class SnapshotPosicaoOracle {
    private static final String INSERIR = """
            INSERT INTO estoque_snapshot_posicao
                (captura_id, capturado_em, sku, local_codigo, quantidade_fisica, quantidade_reservada)
            VALUES (?, ?, ?, ?, ?, ?)
            """;
    private static final String BUSCAR = """
            SELECT capturado_em, sku, local_codigo, quantidade_fisica, quantidade_reservada
            FROM estoque_snapshot_posicao WHERE captura_id = ?
            """;

    public record Captura(UUID id, Instant instante, EstoqueLocalizado.Posicao posicao) {
        public Captura {
            Objects.requireNonNull(id, "id");
            instante = Objects.requireNonNull(instante, "instante").truncatedTo(ChronoUnit.MICROS);
            Objects.requireNonNull(posicao, "posicao");
            validarCodigo(posicao.sku(), "sku");
            validarCodigo(posicao.local(), "local");
        }
    }

    /** Insere uma captura; não sobrescreve UUIDs existentes. */
    public void registrar(Connection conexao, Captura captura) throws SQLException {
        Objects.requireNonNull(conexao, "conexao");
        Objects.requireNonNull(captura, "captura");
        try (var stmt = conexao.prepareStatement(INSERIR)) {
            var posicao = captura.posicao();
            stmt.setString(1, captura.id().toString());
            stmt.setObject(2, captura.instante().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
            stmt.setString(3, posicao.sku());
            stmt.setString(4, posicao.local());
            stmt.setInt(5, posicao.quantidadeFisica());
            stmt.setInt(6, posicao.quantidadeReservada());
            stmt.executeUpdate();
        }
    }

    public Optional<Captura> consultar(Connection conexao, UUID id) throws SQLException {
        Objects.requireNonNull(conexao, "conexao");
        Objects.requireNonNull(id, "id");
        try (var stmt = conexao.prepareStatement(BUSCAR)) {
            stmt.setString(1, id.toString());
            try (var dados = stmt.executeQuery()) {
                if (!dados.next()) return Optional.empty();
                var instante = dados.getObject(1, OffsetDateTime.class).toInstant();
                var posicao = new EstoqueLocalizado.Posicao(
                        dados.getString(2), dados.getString(3), dados.getInt(4), dados.getInt(5));
                return Optional.of(new Captura(id, instante, posicao));
            }
        }
    }

    private static void validarCodigo(String codigo, String campo) {
        if (codigo == null || codigo.isBlank() || codigo.codePointCount(0, codigo.length()) > 100) {
            throw new IllegalArgumentException(campo + " deve ter de 1 a 100 caracteres");
        }
    }
}
