package com.snapsort.category;

import com.pgvector.PGvector;
import com.snapsort.category.CategoryDtos.CategoryView;
import com.snapsort.category.CategoryDtos.ExampleView;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Every query is filtered by user_id: that line is what keeps categories personal. */
@Repository
public class CategoryRepository {

    public enum ExampleSource { SEED, CORRECTION }

    public record Match(long categoryId, double similarity) {
    }

    private final JdbcClient jdbc;

    public CategoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<CategoryView> list(long userId) {
        return jdbc.sql("""
                SELECT c.id, c.name, c.color, COUNT(e.id)::int AS example_count
                FROM categories c LEFT JOIN category_examples e ON e.category_id = c.id
                WHERE c.user_id = :uid
                GROUP BY c.id ORDER BY lower(c.name)""")
                .param("uid", userId).query(CategoryView.class).list();
    }

    public List<ExampleView> examples(long userId) {
        return jdbc.sql("""
                SELECT id, category_id, phrase, source FROM category_examples
                WHERE user_id = :uid ORDER BY category_id, id""")
                .param("uid", userId).query(ExampleView.class).list();
    }

    /** Case-insensitive: "snacks" and "Snacks" count as the same name. */
    public boolean nameTaken(long userId, String name, Long exceptId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM categories
                               WHERE user_id = :uid AND lower(name) = lower(:name)
                                 AND (CAST(:except AS bigint) IS NULL OR id <> CAST(:except AS bigint)))""")
                .param("uid", userId).param("name", name).param("except", exceptId)
                .query(Boolean.class).single();
    }

    public long create(long userId, String name, String color, float[] nameEmbedding, String model) {
        return jdbc.sql("""
                INSERT INTO categories (user_id, name, color, name_embedding, embedding_model)
                VALUES (:uid, :name, :color, :emb, :model) RETURNING id""")
                .param("uid", userId).param("name", name).param("color", color)
                .param("emb", new PGvector(nameEmbedding)).param("model", model)
                .query(Long.class).single();
    }

    public boolean belongsTo(long userId, long categoryId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM categories WHERE id = :id AND user_id = :uid)")
                .param("id", categoryId).param("uid", userId).query(Boolean.class).single();
    }

    public void rename(long userId, long categoryId, String name, float[] nameEmbedding, String model) {
        jdbc.sql("""
                UPDATE categories SET name = :name, name_embedding = :emb, embedding_model = :model
                WHERE id = :id AND user_id = :uid""")
                .param("name", name).param("emb", new PGvector(nameEmbedding)).param("model", model)
                .param("id", categoryId).param("uid", userId).update();
    }

    public void setColor(long userId, long categoryId, String color) {
        jdbc.sql("UPDATE categories SET color = :color WHERE id = :id AND user_id = :uid")
                .param("color", color).param("id", categoryId).param("uid", userId).update();
    }

    public boolean delete(long userId, long categoryId) {
        return jdbc.sql("DELETE FROM categories WHERE id = :id AND user_id = :uid")
                .param("id", categoryId).param("uid", userId).update() > 0;
    }

    public long addExample(long userId, long categoryId, String phrase, float[] embedding, String model,
                           ExampleSource source, Long itemId) {
        return jdbc.sql("""
                INSERT INTO category_examples (user_id, category_id, phrase, embedding, embedding_model, source, item_id)
                VALUES (:uid, :cid, :phrase, :emb, :model, :source, :item) RETURNING id""")
                .param("uid", userId).param("cid", categoryId).param("phrase", phrase)
                .param("emb", new PGvector(embedding)).param("model", model)
                .param("source", source.name()).param("item", itemId)
                .query(Long.class).single();
    }

    public boolean deleteExample(long userId, long exampleId) {
        return jdbc.sql("DELETE FROM category_examples WHERE id = :id AND user_id = :uid")
                .param("id", exampleId).param("uid", userId).update() > 0;
    }

    public int exampleCount(long userId) {
        return jdbc.sql("SELECT COUNT(*)::int FROM category_examples WHERE user_id = :uid")
                .param("uid", userId).query(Integer.class).single();
    }

    /** The single most similar example (pgvector's <=> is cosine distance, so similarity = 1 - distance). */
    public Optional<Match> nearestExample(long userId, float[] vec) {
        return jdbc.sql("""
                SELECT category_id, 1 - (embedding <=> :q) AS similarity
                FROM category_examples WHERE user_id = :uid
                ORDER BY embedding <=> :q LIMIT 1""")
                .param("q", new PGvector(vec)).param("uid", userId)
                .query(Match.class).optional();
    }

    /** Cold start: no examples yet, so compare against the category names. */
    public Optional<Match> nearestName(long userId, float[] vec) {
        return jdbc.sql("""
                SELECT id AS category_id, 1 - (name_embedding <=> :q) AS similarity
                FROM categories WHERE user_id = :uid AND name_embedding IS NOT NULL
                ORDER BY name_embedding <=> :q LIMIT 1""")
                .param("q", new PGvector(vec)).param("uid", userId)
                .query(Match.class).optional();
    }
}
