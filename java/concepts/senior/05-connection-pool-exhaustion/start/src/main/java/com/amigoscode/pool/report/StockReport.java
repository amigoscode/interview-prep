package com.amigoscode.pool.report;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * The low-stock report, written with plain JDBC straight on the DataSource. Every connection taken
 * from the pool must be given back with close().
 */
@Component
public class StockReport {

    private static final String SQL = """
            select id, name, stock
              from product
             where stock < ?
             order by stock, id
             limit ?
            """;

    private final DataSource dataSource;

    public StockReport(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public List<StockLine> lowStock(int below, int limit) {
        try {
            Connection connection = dataSource.getConnection();
            PreparedStatement statement = connection.prepareStatement(SQL);
            statement.setInt(1, below);
            statement.setInt(2, limit);
            ResultSet rows = statement.executeQuery();
            List<StockLine> lines = new ArrayList<>();
            while (rows.next()) {
                lines.add(new StockLine(rows.getLong("id"), rows.getString("name"), rows.getInt("stock")));
            }
            rows.close();
            statement.close();
            connection.close();
            return lines;
        } catch (SQLException e) {
            throw new ReportRejectedException("Postgres refused the low-stock report: " + e.getMessage(), e);
        }
    }
}
