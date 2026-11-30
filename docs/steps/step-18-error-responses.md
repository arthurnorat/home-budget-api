# Step 18 — Respostas de erro padronizadas

## Objetivo
Fazer todo erro da API responder com o mesmo corpo JSON, com um status
coerente e sem expor detalhes internos.

Antes conviviam três formatos: um para validação (422), outro para gasto
inexistente (404) e o corpo padrão do Spring para o resto (id que não é UUID,
JSON malformado, mês inválido, método errado). Esse último nem dizia o que
estava errado. Agora há um formato só:

```json
{
  "status": 400,
  "code": "INVALID_PARAMETER",
  "message": "A request parameter has an invalid value",
  "errors": { "id": "must be a UUID" }
}
```

Os status que os clientes já usavam (201, 200, 204, 404, 422, 503) não
mudaram. A tabela de situação por status está em "Error responses", no
`CLAUDE.md`.

O step vem antes da autenticação para que os erros 401 e 403 dela já nasçam
neste formato.

## Decisões

### Formato do corpo
| Opção | Oferece | Custa |
|---|---|---|
| **Envelope próprio** `{status, code, message, errors}` | Quatro chaves fixas: um único tipo decodifica qualquer erro em cada cliente; mantém `status` e `errors`, que o 422 já usava | Não é padrão: quem chega de fora precisa ler o contrato |
| RFC 9457 Problem Details | Padrão da IETF; o Spring já gera (`ProblemDetail`) | O identificador é o `type`, uma URI que deveria apontar para uma documentação que não existe; erros por campo seriam uma extensão própria do mesmo jeito |
| Estender o formato antigo | Nenhuma chave some | Continua sem identificador estável |

O envelope próprio vence porque os quatro clientes são conhecidos e nenhum
lia o corpo dos erros: não havia compatibilidade a preservar. Problem
Details passaria a valer se a API fosse aberta a terceiros.

### Por que um `code` além do status
O status diz a categoria; o `code` diz qual problema. Apagar um gasto já
removido e chamar uma rota inexistente respondem 404 os dois, mas
`EXPENSE_NOT_FOUND` e `ROUTE_NOT_FOUND` deixam o cliente separar "alguém já
apagou" de "o app tem um defeito". O `message` e os textos em `errors` são
para quem desenvolve e podem mudar; o cliente decide pelo `code`.

`errors` está sempre presente, vazio quando não se aplica, para que Swift e
Kotlin decodifiquem sem campo opcional.

### Como cobrir os erros do próprio Spring
Vários erros acontecem antes do controller: converter `abc` em `UUID`, ler o
JSON, achar método para `PATCH`.

| Opção | Oferece | Custa |
|---|---|---|
| Um `@ExceptionHandler` por exceção do Spring | Tudo explícito | Mais de quinze exceções; a esquecida volta ao formato antigo |
| **Estender `ResponseEntityExceptionHandler`** | O Spring já dá o status certo a cada uma e passa todas por um único método, onde o corpo é trocado | É preciso conhecer a classe base |
| `spring.mvc.problemdetails.enabled` | Zero código | Gera Problem Details, descartado acima |

### 400 ou 422
400 para o que não pôde ser lido; 422 para o que foi lido e quebra uma
regra. `category: "FOOD"` é 400, porque o Jackson nem consegue montar o
`ExpenseRequest`; `amount: -5` é um inteiro legível que quebra `@Positive`,
então é 422.

### Cada campo só aceita o tipo do contrato
Por padrão, o Jackson tolera tipos errados: converte `10.5` em 10, perdendo
centavos; `"100"` (texto) em 100; e `"category": 0` na categoria da posição
0 do enum, `FIXED`. Esta última é a mais perigosa: se a ordem do enum mudar,
o mesmo número passa a significar outra categoria. As três tolerâncias foram
desligadas e respondem 400, porque o contrato diz inteiro e nome de
categoria. O custo é pequeno: os quatro clientes já enviam o tipo certo.
Número enviado em `description` continua aceito, porque virar texto não perde
informação.

### `month` passa a ser obrigatório
| Opção | Oferece | Custa |
|---|---|---|
| Opcional, usando o mês atual | Nenhum contrato muda | O "mês atual" é o do relógio do servidor, em UTC no Cloud Run: entre 21h e meia-noite do último dia do mês, em Brasília, ele já é o mês seguinte, e o cliente mostra o mês errado sem aviso |
| **Obrigatório** | O mês é sempre o do usuário; quem esquecer o parâmetro descobre na hora, com 400 | Muda o contrato |

Obrigatório vence porque os quatro clientes já enviam `month`: ninguém
quebra, e a armadilha do fuso deixa de existir. Sem o parâmetro, ou com ele
vazio, a API responde 400 com `INVALID_PARAMETER` e `errors.month`.

### Erros que nascem antes do Spring MVC
Duas respostas não passam pelo `@RestControllerAdvice`, porque são geradas
antes dele:

| Erro | Quem gera | Status |
|---|---|---|
| Origem ou método recusado pelo CORS | O `CorsProcessor` do Spring, chamado pelo *handler mapping* antes do controller | 403 |
| URL que não pode ser lida (`[`, `%zz`) | O Tomcat, que lê a requisição antes de entregá-la ao Spring | 400 |

| Opção | Oferece | Custa |
|---|---|---|
| Aceitar e documentar | Nenhum código | Dois formatos a mais no contrato (texto puro e HTML) |
| **Trocar só quem escreve o corpo** | O status continua o do Spring e o do Tomcat; só o corpo vira `ApiError` | Duas classes que conversam com o interior do Spring e do Tomcat |
| Um filtro de CORS próprio | Controle total | Reescrever uma regra de segurança que o Spring já faz bem |

Trocar só quem escreve vence: o formato fica único sem mexer na decisão de
recusar, que continua do Spring e do Tomcat. O navegador esconde do
JavaScript o corpo de uma recusa de CORS, então o app web não ganha nada
com ele; o ganho é para quem chama a API por outras ferramentas.

### Mensagens sempre em inglês
As mensagens do Bean Validation seguiam o `Accept-Language` e o idioma do
servidor, então a mesma requisição respondia em português numa máquina e em
inglês no Cloud Run. Fixar o idioma em inglês deixa tudo consistente; o
usuário final nunca vê esses textos.

## Como o código funciona

### `exception/ApiError.java`
O DTO de erro, um `record`. Os métodos `of` são **fábricas estáticas**:
métodos que criam o objeto no lugar do construtor e escondem detalhes
repetidos. O `of(HttpStatus)` usa o nome do status como `code` e serve de
reserva para qualquer erro não previsto.

### `exception/GlobalExceptionHandler.java`
Continua sendo o único `@RestControllerAdvice`, agora estendendo
`ResponseEntityExceptionHandler`. Essa classe do Spring já trata as exceções
do Spring MVC: para cada uma chama um método `protected` específico, e todos
terminam em `handleExceptionInternal`. Os métodos devolvem `ResponseEntity`,
o objeto que representa a resposta inteira: status, cabeçalhos e corpo.

A classe tem três grupos de métodos:
1. **Exceções de domínio**, com `@ExceptionHandler`: gasto inexistente (404),
   falha do Firestore (503) e `Exception`, que pega tudo o que sobrou e
   responde 500. Esse último registra o stack trace no log e não manda
   detalhes ao cliente. O Spring sempre escolhe o handler mais específico.
2. **Erros do Spring com detalhe**, sobrescrevendo métodos da classe base:
   validação (422), corpo ilegível, parâmetro ausente ou não convertido e
   rota inexistente. O corpo ilegível usa **pattern matching** de `instanceof`
   para achar o campo culpado: `ex.getCause() instanceof
   MismatchedInputException mismatch` testa o tipo e já declara a variável
   convertida.
3. **A reserva**, por onde passam todas as respostas da classe base:

```java
ApiError error = body instanceof ApiError apiError ? apiError : ApiError.of(status);
HttpHeaders responseHeaders = new HttpHeaders();
responseHeaders.putAll(headers);
responseHeaders.setContentType(MediaType.APPLICATION_JSON);
```

Se o grupo 2 já montou um `ApiError`, ele fica; senão (405, 406, 415...), o
corpo vira `ApiError.of(status)`. Os cabeçalhos do Spring são copiados para
preservar o `Allow` de um 405.

O auxiliar `describeExpected` transforma o tipo esperado numa frase ("must
be a UUID"; num enum, a lista de valores aceitos), para que a resposta nunca
copie a mensagem da exceção, que traz nomes de classes internas.

### `application.properties`
`spring.web.locale=en` com `spring.web.locale-resolver=fixed` fixa o idioma
das mensagens. `spring.jackson.deserialization.accept-float-as-int=false`
faz um decimal num campo inteiro ser erro;
`spring.jackson.mapper.allow-coercion-of-scalars=false` faz o mesmo com um
número escrito como texto; e
`spring.jackson.deserialization.fail-on-numbers-for-enums=true` recusa a
posição numérica de um enum.

### `exception/JsonCorsProcessor.java`
Estende o `DefaultCorsProcessor`, a classe do Spring que decide se uma
requisição de outra origem passa. Só o método `rejectRequest`, que escreve a
recusa, é sobrescrito: a decisão continua a do Spring, com o mesmo 403.

### `exception/JsonErrorReportValve.java`
No Tomcat, uma **valve** é uma peça que intercepta cada requisição na
entrada e na saída do servidor. A `ErrorReportValve` padrão escreve a página
HTML de erro; esta subclasse sobrescreve `report` para escrever um
`ApiError` com o nome do status como `code` (`BAD_REQUEST`). É o Tomcat
quem cria a valve, não o Spring, por isso ela usa um `ObjectMapper` próprio.

### `exception/ErrorResponseConfig.java`
Instala as duas peças:
- Um **`BeanPostProcessor`**: um objeto que o Spring chama para cada bean
  criado, antes de entregá-lo. Ele troca o `CorsProcessor` de todo
  `AbstractHandlerMapping`, inclusive o que atende rotas inexistentes. O
  método é `static` porque precisa existir antes dos beans que processa.
- Um **`WebServerFactoryCustomizer`**: ajusta o Tomcat embutido antes de ele
  subir. Remove a `ErrorReportValve` que o Spring Boot já tinha posto e põe
  a nova. Também a registra no `Host`, que é o componente do Tomcat dono
  dessas valves, para que ele não acrescente a padrão de novo ao iniciar.

## Conexão com a próxima etapa
A autenticação começa no step-19 e traz os erros 401 e 403, que viram mais
dois códigos no mesmo `ApiError`. Os erros do Spring Security, porém, nascem
num filtro, antes de o `@RestControllerAdvice` atuar. Por isso será preciso
escrever esse corpo a partir do próprio filtro.
