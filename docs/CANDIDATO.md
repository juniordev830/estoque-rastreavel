# Candidato interno 0.1.0

Biblioteca de domínio Java 17 em memória sem dependências de produção além do JDK.
O candidato contém fontes, documentação e exemplos fictícios; não inclui JDK,
JUnit, Oracle JDBC, imagens de contêiner, banco, credenciais ou dados. O adaptador
JDBC é opcional; o consumidor fornece o driver e a infraestrutura externos.
Não existe licença autoral declarada; o pacote não autoriza redistribuição.

Na raiz do clone, com Python 3 e JDK 17:

```sh
python3 scripts/package_candidate.py estoque-rastreavel-0.1.0.zip
python3 scripts/test_candidate.py
```

O empacotador recusa arquivos não regulares, links simbólicos e links físicos
múltiplos. Compara identidade, tamanho, links e metadados de modificação
do descritor antes/depois da leitura com o caminho atual. Uma alteração
detectada interrompe a coleta ou a publicação do ZIP. Cada fonte tem limite de
2.000.000 bytes; o conjunto inteiro é reconferido antes da montagem e novamente
antes da publicação exclusiva por hardlink. O ZIP temporário é validado por CRC
e lista, sincronizado e removido ao final, inclusive em falha. O destino deve
suportar hardlinks; arquivo existente não é sobrescrito. Os testes usam arquivos
fictícios e simulam substituições e alterações concorrentes. Essa verificação
não bloqueia escritores externos nem garante um snapshot de todos os arquivos
ou proteção completa contra corridas adversariais; use diretórios confiáveis.

O teste gera dois ZIPs iguais, confere manifesto SHA-256, extrai em diretório
limpo, compila com javac e executa o consumidor de depósito, transferência e
reserva, além de validar a trilha por ID de duas reservas idênticas, o CSV rastreável, a contagem de eventos sem identificação, a rejeição de filtros de consulta malformados e a rejeição de catálogo não associado ao estoque, sem baixar dependências nem conectar a banco. Dentro da extração:

```sh
mkdir classes
javac --release 17 -encoding UTF-8 -d classes $(find src/main/java -name '*.java')
java --class-path classes examples/PrimeiroEstoque.java
java --class-path classes examples/MedirRelatorios.java
```

O benchmark inclui resumo, CSV, reposição e verificações de quantidade para
100, 1.000 e 5.000 SKUs fictícios (cinco amostras após aquecimento). Não mede
cadastro, persistência Oracle, concorrência ou desempenho de produção.

Para reverter preserve e recompile as fontes anteriores. O domínio não salva
automaticamente seu estado; snapshots opcionais Oracle são capturas de posições,
não backup transacional completo nem restauração de eventos. O consumidor deve
prover persistência, autenticação, autorização e recuperação quando necessárias.
Relatórios incluem detalhes do estoque; restrinja acesso e use renderizador
Markdown seguro. O escape de HTML/sintaxe em campos não substitui sanitização
de HTML renderizado e não impede autolinks de extensões.
