package com.amigoscode.pool.report;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/reports/low-stock?below=100&limit=20 */
@RestController
public class StockReportController {

    private final StockReport report;

    public StockReportController(StockReport report) {
        this.report = report;
    }

    @GetMapping("/api/reports/low-stock")
    public List<StockLine> lowStock(@RequestParam(defaultValue = "100") int below,
                                    @RequestParam(defaultValue = "20") int limit) {
        return report.lowStock(below, limit);
    }
}
