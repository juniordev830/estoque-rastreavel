CREATE TABLE estoque_snapshot_posicao (
    captura_id          VARCHAR2(36 CHAR) PRIMARY KEY,
    capturado_em        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    sku                 VARCHAR2(100 CHAR) NOT NULL,
    local_codigo        VARCHAR2(100 CHAR) NOT NULL,
    quantidade_fisica   NUMBER(10,0) NOT NULL,
    quantidade_reservada NUMBER(10,0) NOT NULL,
    CONSTRAINT estoque_snapshot_fisico_ck
        CHECK (quantidade_fisica BETWEEN 0 AND 2147483647),
    CONSTRAINT estoque_snapshot_reserva_ck
        CHECK (quantidade_reservada BETWEEN 0 AND quantidade_fisica)
)
