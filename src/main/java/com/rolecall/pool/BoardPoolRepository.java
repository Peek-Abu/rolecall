package com.rolecall.pool;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BoardPoolRepository extends JpaRepository<BoardPool, Long> {
  Optional<BoardPool> findByProviderAndToken(Provider provider, String token);

  List<BoardPool> findByActiveTrueAndStatusNot(BoardStatus status);
}
