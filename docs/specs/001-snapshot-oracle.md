# 001: snapshot de uma posição de estoque em Oracle

## Objetivo e critérios

1. O adaptador JDBC optativo grava uma posição existente com UUID,
   instante UTC, SKU, depósito, saldo físico e reservado. Ler pelo UUID
   em outra conexão recupera os mesmos campos e o saldo disponível.
2. UUID repetido não sobrescreve uma captura anterior. Consultar UUID
   ausente devolve vazio. Se o chamador reverter a transação, não há captura.
3. Tanto JDBC quanto as restrições da tabela preservam os invariantes
   de saldo. O código não cria tabelas, abre conexões ou decide commit.
4. O build padrão continua em memória. Apenas o perfil Maven de integração
   inclui o driver Oracle, e os testes confirmam a identidade do banco.
   A CI usa dados fictícios, usuário específico e Oracle efêmero em loopback.

## Execução

`mvn -B test` executa a suíte padrão. Com Docker, Bash e OpenSSL,
`bash scripts/testar-oracle.sh` cria uma instância descartável e roda
`mvn -B -Poracle-it verify`. O teste aplica o mesmo DDL documentado
em um schema de teste novo, sem remover dados de outras instâncias.

Fora do escopo: trocar o estoque em memória, migrar dados, sincronizar
módulos, implantar um banco ou registrar credenciais no repositório.
