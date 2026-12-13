package com.amigoscode.errors.demo;

import com.amigoscode.errors.ErrorHandlingApplication;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The real application, started quietly on a free port and reset to the five orders of seed.sql.
 * What it logs is caught by LogCapture, so the tools can print it next to each response.
 */
final class App implements AutoCloseable {

    final ConfigurableApplicationContext context;
    final JdbcTemplate jdbc;
    final Http http;
    final LogCapture logs;

    private App(ConfigurableApplicationContext context) {
        this.context = context;
        this.jdbc = context.getBean(JdbcTemplate.class);
        this.http = new Http("http://localhost:" + context.getEnvironment().getProperty("local.server.port"));
        this.logs = LogCapture.install();
    }

    static App start(String... extraArgs) {
        SpringApplication app = new SpringApplication(ErrorHandlingApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        String[] args = new String[extraArgs.length + 2];
        args[0] = "--server.port=0";
        args[1] = "--logging.level.root=ERROR";
        System.arraycopy(extraArgs, 0, args, 2, extraArgs.length);
        App started = new App(app.run(args));
        started.reset();
        return started;
    }

    void reset() {
        Db.reset(context.getBean(DataSource.class));
        logs.drain();
    }

    Map<Long, Map<String, String>> snapshot() {
        return Db.snapshot(jdbc);
    }

    @Override
    public void close() {
        context.close();
    }
}
