# Dockerfile multi-stage do LedgerLens.
#
# Java 25 é a versão fixada em `pom.xml` (`java.version`); a mesma versão aparece nos dois
# estágios para não existir a diferença clássica de "compilou no 25, roda no 21".

# ---------------------------------------------------------------------------------------
# Estágio 1: build
# ---------------------------------------------------------------------------------------
FROM eclipse-temurin:25-jdk AS build

WORKDIR /app

# Só o necessário para resolver dependências primeiro: o `pom.xml` e o wrapper. Enquanto o
# POM não mudar, esta camada (e a de baixo, que baixa tudo) é reaproveitada do cache — o
# código-fonte pode mudar à vontade sem repuxar Maven.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# `go-offline` falha em projetos com plugins exóticos, e o PIT não é necessário para o jar.
# O `|| true` é deliberado: o objetivo é *aquecer* o cache, não ser a fonte de verdade —
# o `package` abaixo resolve o que faltar. Se falhar, o build continua e o custo é refazer
# os downloads, nunca gerar um jar errado.
RUN ./mvnw -B -q dependency:go-offline -DskipTests || true

COPY src/ src/

# `-DskipTests` porque o CI roda a suíte; a imagem não precisa carregar o custo dos
# Testcontainers (que exigem Docker) dentro do build da imagem.
RUN ./mvnw -B -q package -DskipTests

# ---------------------------------------------------------------------------------------
# Estágio 2: runtime
# ---------------------------------------------------------------------------------------
# `25-jre` (não `-jdk`): o runtime não compila nada. A variante-alpine não é usada porque
# o Temurin 25 ainda não publica `25-jre-alpine` estável para esta linha; `25-jre` já é a
# imagem enxuta suportada.
FROM eclipse-temurin:25-jre

# Usuário não-root. `eclipse-temurin` já traz um usuário `nobody`, mas um usuário próprio
# deixa claro o dono do processo e evita depender de detalhe de imagem base.
RUN groupadd --system --gid 1001 app \
    && useradd --system --uid 1001 --gid app --no-create-home --shell /usr/sbin/nologin app

WORKDIR /app

# Só o jar entra na imagem: nem `src`, nem `pom.xml`, nem `.mvn`. Nada de segredo é copiado —
# as credenciais vêm de variável de ambiente em runtime (DEMO_USER/DEMO_PASSWORD).
COPY --from=build --chown=app:app /app/target/*.jar /app/app.jar

USER app

# 70% da RAM do container: deixa folga para metaspace, threads e page cache sem o JVM
# enxergar o limite do host (em container pequeno, o default de 25% desperdiça memória).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70"

# O Render injeta PORT; localmente o default é 8080.
ENV PORT=8080
EXPOSE 8080

# Sem HEALTHCHECK: exigiria instalar curl/wget na imagem final, o que engorda justamente a
# camada que este Dockerfile tenta manter pequena. O Render e o docker-compose fazem health
# check por HTTP de fora.
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
