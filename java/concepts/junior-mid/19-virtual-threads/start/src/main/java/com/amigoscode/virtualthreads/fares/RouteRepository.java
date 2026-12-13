package com.amigoscode.virtualthreads.fares;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RouteRepository {

    private final JdbcTemplate jdbc;

    public RouteRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Route> find(String code) {
        return jdbc.query("select code, origin, destination from route where code = ?",
                (rs, row) -> new Route(rs.getString("code"), rs.getString("origin"), rs.getString("destination")), code)
                .stream().findFirst();
    }

    public List<Route> findAll() {
        return jdbc.query("select code, origin, destination from route order by code",
                (rs, row) -> new Route(rs.getString("code"), rs.getString("origin"), rs.getString("destination")));
    }
}
