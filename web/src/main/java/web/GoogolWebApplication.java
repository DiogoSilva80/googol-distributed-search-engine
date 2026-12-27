package web;

import common.Config;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Paths;

/*
    Ponto de entrada do servidor web do Googol (meta 2).
    @SpringBootApplication junta @Configuration, @EnableAutoConfiguration e @ComponentScan:
    o Spring procura componentes (@Controller, @Service, ...) só no pacote "web" e subpacotes,
    por isso as classes da meta 1 (gateway, common, ...) são compiladas mas não viram beans.

    Antes de arrancar o Spring, lê o googol.properties da meta 1 (onde está a Gateway) e prepara o
    RMI desta JVM (IP anunciado nos callbacks e tempos limite). A configuração é registada como bean,
    para ser injetada nos serviços (por exemplo, no GatewayService).

    Arranque: java -jar googol-web-2.0.jar [ficheiro.properties]
    Sem argumento usa ./googol.properties ou, se não existir, ../googol.properties
    (o caso de correr a partir da pasta web, com o ficheiro na raiz do projeto).
*/
@SpringBootApplication
public class GoogolWebApplication {

    public static void main(String[] args) {
        String path = configPath(args);
        Config config;
        try {
            config = Config.load(path);
            // Tem de ser antes da primeira chamada remota (o RMI lê estas propriedades uma só vez)
            config.applyLocalHostname();
        } catch (NoSuchFileException e) {
            Config.exitWithError("configuration file not found: " + path);
            return;
        } catch (IOException | IllegalArgumentException e) {
            Config.exitWithError("invalid configuration in " + path + ": " + e.getMessage());
            return;
        }

        SpringApplication app = new SpringApplication(GoogolWebApplication.class);
        // A configuração passa a ser um bean (singleton) do contexto do Spring
        app.addInitializers(context -> context.getBeanFactory().registerSingleton("googolConfig", config));
        app.run(args);
    }

    // Caminho do googol.properties: o primeiro argumento que não seja uma opção do Spring ("--...")
    public static String configPath(String[] args) {
        for (String arg : args) {
            if (!arg.startsWith("--")) {
                return arg;
            }
        }
        if (Files.exists(Paths.get(Config.DEFAULT_FILE))) {
            return Config.DEFAULT_FILE;
        }
        return Paths.get("..", Config.DEFAULT_FILE).toString();
    }
}
