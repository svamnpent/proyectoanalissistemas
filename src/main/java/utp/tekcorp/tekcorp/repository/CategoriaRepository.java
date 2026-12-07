package utp.tekcorp.tekcorp.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import utp.tekcorp.tekcorp.model.Categoria;

public interface CategoriaRepository extends JpaRepository<Categoria, Long> {
}