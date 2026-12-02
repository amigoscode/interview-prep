package com.amigoscode.batching.price;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceChangeRepository extends JpaRepository<PriceChange, UUID> {
}
