# Step 18 — Respostas de erro padronizadas

## Objetivo
Fazer **todo** erro da API responder com o mesmo corpo JSON, com um status 4xx ou 5xx coerente e sem expor detalhes
internos. Antes deste step havia três formatos convivendo:

| Situação | Corpo antes |
|---|---|
| Campo inválido (422) | `{"status":422,"errors":{"amount":"deve ser maior que 0"}}` |
| Gasto inexistente (404) | `{"status":404,"error":"Expense not found: ..."}` |
| Id que não é UUID, JSON malformado, mês inválido (400), método errado (405)... | `{"timestamp":"...","status":400,"error":"Bad Request","path":"/expenses/abc"}`, o corpo padrão do Spring |

Um cliente que quisesse mostrar uma mensagem útil teria de conhecer os três. Além disso, o terceiro formato não diz
**o que** estava errado. Depois deste step existe um formato só:

```json
{
  "status": 400,
  "code": "INVALID_PARAMETER",
  "message": "A request parameter has an invalid value",
  "errors": { "id": "must be a UUID" }
}
```

Os códigos de status que os quatro clientes já usavam (201, 200, 204, 404, 422, 503) **não mudaram**. O contrato
completo, com a tabela de situação por status, está na seção "Error responses" do `CLAUDE.md`.

Este step existe antes da autenticação de propósito: a autenticação vai criar erros novos (401 e 403), e eles já
nascem neste formato.

## Decisões

### Qual formato de corpo
| Opção | O que oferece | O que custa |
|---|---|---|
| **Envelope próprio** `{status, code, message, errors}` | Quatro chaves, sempre presentes: um único `struct`/`data class`/`interface` em cada cliente decodifica qualquer erro. Mantém os nomes `status` e `errors` que o 422 já usava. O `code` distingue erros de mesmo status | Não é um padrão: quem chega de fora precisa ler o contrato |
| RFC 9457 Problem Details (`application/problem+json`, com `type`, `title`, `status`, `detail`, `instance`) | É um padrão da IETF e o Spring já sabe gerar (`ProblemDetail`); ferramentas e bibliotecas o reconhecem | O identificador do erro é o `type`, uma URI que deveria apontar para uma página de documentação que este projeto não tem; sem ela todo erro vira `about:blank` e só o status diferencia. Erros por campo não fazem parte do padrão: seria uma extensão própria do mesmo jeito. O `detail` gerado pelo Spring fala de classes Java |
| Só estender o formato antigo (`error` para texto, `errors` para campos) | Nenhuma chave some | Continua sem um identificador estável; `error` e `errors` lado a lado confundem |

O envelope próprio vence aqui. A API tem quatro clientes conhecidos, todos do mesmo dono, e nenhum deles lia o
corpo dos erros (todos decidem só pelo status), então não havia compatibilidade a preservar nem consumidores
externos que se beneficiassem do padrão. O que os clientes ganham de verdade é o `code`. O Problem Details passaria
a valer a pena se a API fosse aberta a terceiros.

### Por que um `code` além do status
O status HTTP diz a **categoria** do problema; o `code` diz **qual** problema. Exemplo real desta API: `DELETE
/expenses/{id}` de um gasto que já foi apagado responde 404, e chamar uma rota que não existe (`/expense`, sem o
"s") também responde 404. Para o usuário são coisas bem diferentes: a primeira é "alguém já removeu este gasto", a
segunda é um defeito do app. Com `EXPENSE_NOT_FOUND` e `ROUTE_NOT_FOUND` o cliente consegue separar as duas.

O `message` e os textos dentro de `errors` são para quem desenvolve, em inglês, e podem mudar. O cliente decide pelo
`code` (e pelo nome do campo em `errors`) e mostra o seu próprio texto em português.

### `errors` sempre presente
`errors` poderia aparecer só nos erros de campo. Ficou **sempre presente**, vazio (`{}`) quando não se aplica,
porque um formato com chaves fixas é mais simples de decodificar em Swift e Kotlin: nenhum campo opcional.

### Como cobrir os erros do próprio Spring
Vários erros acontecem antes de o controller ser chamado: o Spring não consegue converter `abc` em `UUID`, não
consegue ler o JSON, não acha método para `PATCH`. Para cada um ele lança uma exceção própria.

| Opção | O que oferece | O que custa |
|---|---|---|
| Um `@ExceptionHandler` escrito à mão para cada exceção do Spring | Tudo explícito | São mais de quinze exceções; é fácil esquecer uma, e a esquecida volta ao formato antigo ou vira 500 |
| **Estender `ResponseEntityExceptionHandler`** | A classe base do Spring já trata todas elas com o status certo e passa por um único método (`handleExceptionInternal`), onde o corpo é trocado pelo nosso | É preciso conhecer a classe base para entender de onde vêm os status |
| Ligar `spring.mvc.problemdetails.enabled` | Zero código | Gera Problem Details, descartado acima |

Estender a classe base vence: o status vem do Spring, que conhece o HTTP melhor do que uma lista manual, e o corpo
vem de um único lugar.

### Status de cada caso novo
- **400 para o que não pôde ser lido, 422 para o que foi lido e é inválido.** `category: "FOOD"` e
  `date: "25/04/2026"` respondem 400, e não 422, porque o Jackson nem consegue montar o objeto `ExpenseRequest`: não
  existe valor `FOOD` no enum. Já `amount: -5` é um inteiro perfeitamente legível que quebra uma regra (`@Positive`),
  então é 422. Além disso, 400 já era o status desses casos; só o corpo mudou.
- **Mês ausente continua valendo o mês atual.** `GET /expenses` sem `month` responde 200 com o mês corrente, como
  antes. Exigir o parâmetro seria mais seguro (o "mês atual" é o do relógio do servidor, em UTC no Cloud Run), mas
  mudaria um status que hoje funciona. Ficou registrado como dívida abaixo.

### Valor decimal em `amount` passa a ser recusado
Enviar `"amount": 10.5` respondia **201 e gravava 10**: o Jackson, por padrão, aceita um número decimal onde se
espera um inteiro e descarta a parte fracionária. Para um campo de dinheiro em centavos isso é perder dado em
silêncio. A propriedade `spring.jackson.deserialization.accept-float-as-int=false` desliga esse comportamento, e o
caso agora responde 400. Os quatro clientes arredondam para inteiro antes de enviar, então nenhum é afetado.

### Idioma das mensagens
As mensagens do Bean Validation (`must not be blank`) são traduzidas conforme o `Accept-Language` da requisição e,
na falta dele, conforme o idioma do computador onde a API roda. Por isso a mesma requisição respondia "não deve
estar em branco" na minha máquina e `must not be blank` no Cloud Run. Como as outras mensagens da API são fixas em
inglês, `spring.web.locale=en` com `spring.web.locale-resolver=fixed` faz todas saírem em inglês sempre. A
alternativa, traduzir tudo conforme o cliente, exigiria arquivos de mensagens para um texto que o usuário final nem
vê.

## Como o código funciona

### `exception/ApiError.java`
```java
public record ApiError(int status, String code, String message, Map<String, String> errors) {
    public static ApiError of(HttpStatus status, String code, String message) { ... }
    public static ApiError of(HttpStatus status, String code, String message, Map<String, String> errors) { ... }
    public static ApiError of(HttpStatus status) {
        return of(status, status.name(), status.getReasonPhrase());
    }
}
```
É o DTO de erro: um `record`, como os outros DTOs do projeto. Os três métodos `of` são **fábricas estáticas**
(métodos que criam o objeto no lugar do construtor), para que quem chama não precise repetir `status.value()` nem
`Map.of()`. A terceira fábrica é a reserva: recebe só o status e usa o **nome do enum** como código.
`HttpStatus.METHOD_NOT_ALLOWED.name()` devolve `"METHOD_NOT_ALLOWED"` e `getReasonPhrase()` devolve
`"Method Not Allowed"`. Assim, um erro do Spring que ninguém previu ainda sai no formato certo.

### `exception/GlobalExceptionHandler.java`
A classe continua sendo o único `@RestControllerAdvice`, mas agora **estende** `ResponseEntityExceptionHandler`.

**`ResponseEntityExceptionHandler`** é uma classe do Spring que já tem um `@ExceptionHandler` para as exceções do
Spring MVC. Para cada uma ela chama um método `protected` específico (por exemplo `handleTypeMismatch`), e todos
terminam em `handleExceptionInternal`. Herdar dela permite **sobrescrever** (`@Override`) só os pontos que
interessam.

**`ResponseEntity`** é um objeto que representa a resposta HTTP inteira: status, cabeçalhos e corpo. Antes os
métodos devolviam um `Map` e fixavam o status com `@ResponseStatus`; agora devolvem `ResponseEntity`, porque a
classe base trabalha assim e porque é preciso definir o cabeçalho `Content-Type`.

A classe tem três grupos de métodos.

**1. Exceções de domínio**, com `@ExceptionHandler` como antes:
```java
@ExceptionHandler(ExpenseNotFoundException.class)
public ResponseEntity<ApiError> handleExpenseNotFound(ExpenseNotFoundException ex) {
    return respond(ApiError.of(HttpStatus.NOT_FOUND, "EXPENSE_NOT_FOUND", ex.getMessage()));
}
```
`PersistenceException` responde 503 do mesmo jeito. O terceiro método é novo:
```java
@ExceptionHandler(Exception.class)
public ResponseEntity<ApiError> handleUnexpected(Exception ex) {
    log.error("Unexpected error", ex);
    return respond(ApiError.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected server error"));
}
```
`Exception` é a mãe de todas as exceções, então este método pega tudo o que nenhum outro pegou. Isso **não** é o
"catch genérico que engole o erro" que as regras do projeto proíbem: o erro é registrado no log com o stack trace
completo e o cliente recebe um 500 honesto. O que fica de fora da resposta é o detalhe interno (mensagem da exceção,
nomes de classes), que não ajuda o cliente e pode ajudar um atacante. O Spring escolhe sempre o handler **mais
específico**: uma `ExpenseNotFoundException` vai para o método dela, nunca para este.

**2. Erros do Spring que merecem detalhe**, sobrescrevendo métodos da classe base:

- `handleMethodArgumentNotValid`: um campo quebrou uma regra do Bean Validation. A classe base responderia 400; o
  método monta o corpo e passa **422**, que é o status que a API sempre usou. O mapa de erros é um `TreeMap`, que
  mantém as chaves em ordem alfabética, para a mesma requisição sempre gerar o mesmo corpo.
- `handleHttpMessageNotReadable`: o corpo não pôde ser lido. A exceção do Spring embrulha a do Jackson, acessível
  por `ex.getCause()`:
  ```java
  if (ex.getCause() instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
  ```
  Esse `instanceof` com um nome depois (`mismatch`) é o **pattern matching** do Java: testa o tipo e, se der certo,
  já declara a variável convertida. `MismatchedInputException` é a exceção do Jackson para "o valor não combina com
  o tipo esperado", e `getPath()` diz em qual campo. Com isso `category: "FOOD"` gera
  `"errors": {"category": "must be one of: FIXED, VARIABLE"}`. Quando não há campo (JSON cortado, corpo vazio),
  `errors` fica vazio.
- `handleTypeMismatch`: um parâmetro da URL não pôde ser convertido, como `abc` em `UUID` ou `2026-13` em
  `YearMonth`. `MethodArgumentTypeMismatchException` traz o nome do parâmetro (`id`, `month`).
- `handleNoResourceFoundException`: nenhuma rota no caminho pedido; responde `ROUTE_NOT_FOUND`.

O método auxiliar `describeExpected` transforma o tipo Java esperado numa frase (`UUID` vira "must be a UUID";
um enum lista os valores aceitos, lidos do próprio enum com `getEnumConstants()`). Ele existe para que a resposta
nunca copie a mensagem da exceção, que contém nomes de classes como `java.util.UUID`. Uma categoria nova no enum
`Category` aparece na mensagem sem mudar este arquivo.

**3. A reserva**, por onde passam todas as exceções tratadas pela classe base:
```java
@Override
protected ResponseEntity<Object> handleExceptionInternal(
        Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
    HttpStatus status = HttpStatus.valueOf(statusCode.value());
    ...
    ApiError error = body instanceof ApiError apiError ? apiError : ApiError.of(status);

    HttpHeaders responseHeaders = new HttpHeaders();
    responseHeaders.putAll(headers);
    responseHeaders.setContentType(MediaType.APPLICATION_JSON);
    return super.handleExceptionInternal(ex, error, responseHeaders, statusCode, request);
}
```
Se um dos métodos do grupo 2 já montou um `ApiError`, ele é mantido. Senão (405, 406, 415 e qualquer outro), o
corpo que a classe base preparou é trocado por `ApiError.of(status)`. Os cabeçalhos que o Spring preparou são
copiados, o que preserva o `Allow: POST, GET` de um 405, e o `Content-Type` é fixado em JSON. Fixar o tipo faz o
erro sair em JSON mesmo quando o cliente pediu outro formato no `Accept`; antes, esse caso respondia 406 com corpo
vazio.

Um exemplo de ponta a ponta, `DELETE /expenses/abc`:
1. O Spring tenta converter `abc` para o parâmetro `UUID id` do controller e lança
   `MethodArgumentTypeMismatchException`. O controller nem é chamado.
2. A classe base reconhece a exceção, decide que o status é 400 e chama `handleTypeMismatch`.
3. O método monta `ApiError(400, "INVALID_PARAMETER", ..., {"id": "must be a UUID"})` e chama
   `handleExceptionInternal`.
4. A reserva vê que o corpo já é um `ApiError`, fixa o `Content-Type` e devolve a resposta.

### `application.properties`
Três propriedades novas, explicadas em "Decisões": `spring.web.locale=en` e `spring.web.locale-resolver=fixed`
(mensagens sempre em inglês) e `spring.jackson.deserialization.accept-float-as-int=false` (decimal em campo inteiro
é erro).

### O que não mudou
Controllers, services e repositories ficaram como estavam. Os controllers continuam sem nenhum `try/catch`: eles
lançam ou deixam passar a exceção, e o tratamento mora num lugar só.

## Riscos e dívida técnica
- **Só vale em produção depois do próximo deploy.** O Cloud Run continua com o código anterior até lá.
- **`month` ausente usa o mês do relógio do servidor**, que no Cloud Run está em UTC: entre 21h e meia-noite do
  último dia do mês, no horário de Brasília, o "mês atual" do servidor já é o seguinte. Os quatro clientes sempre
  enviam `month`, então hoje ninguém é afetado. Tornar o parâmetro obrigatório (400) é uma mudança de contrato a
  decidir.
- **Duas respostas escapam do formato**, porque são geradas antes de o código da API rodar: origem não permitida
  pelo CORS (403 com o texto `Invalid CORS request`) e URL com caracteres que o Tomcat recusa (400 com uma página
  HTML). Estão documentadas no contrato.
- **`"amount": "100"` (texto com dígitos) ainda é aceito** e convertido para 100: o Jackson converte texto em
  número por padrão. Não perde dado, por isso ficou de fora.
- **Não há teste automatizado** garantindo o formato; uma exceção nova do Spring cai na reserva, com o código
  genérico do status.
- Os clientes ainda não leem o corpo do erro. Passar a usar o `code` é trabalho de cada repositório.

## Conexão com a próxima etapa
A Fase 3 (autenticação) começa no step-19. Ela acrescenta dois erros, 401 (sem token ou token inválido) e 403
(usuário não autorizado), que já têm onde encaixar: mais dois códigos no mesmo `ApiError`. Um detalhe a resolver lá:
os erros do Spring Security nascem num filtro, antes do `DispatcherServlet`, e por isso não passam pelo
`@RestControllerAdvice`; será preciso escrever o corpo no formato deste step a partir do próprio filtro.
