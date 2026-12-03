package com.snapsort.category;

import com.snapsort.category.CategoryDtos.CategoryList;
import com.snapsort.category.CategoryDtos.CreateCategory;
import com.snapsort.category.CategoryDtos.UpdateCategory;
import com.snapsort.category.CategoryRepository.ExampleSource;
import com.snapsort.common.ConflictException;
import com.snapsort.common.NotFoundException;
import com.snapsort.model.ModelServiceClient;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CategoryService {

    private final CategoryRepository categories;
    private final ModelServiceClient models;

    public CategoryService(CategoryRepository categories, ModelServiceClient models) {
        this.categories = categories;
        this.models = models;
    }

    @Transactional(readOnly = true)
    public CategoryList list(long userId) {
        return new CategoryList(categories.list(userId), categories.examples(userId));
    }

    /** Creates a category from a label and a few examples, all embedded in one model call. */
    @Transactional
    public long create(long userId, CreateCategory body) {
        String name = body.name().trim();
        requireFreeName(userId, name, null);
        Set<String> examples = new LinkedHashSet<>();  // drop duplicates, keep order
        if (body.examples() != null) {
            body.examples().stream().map(String::trim).filter(s -> !s.isEmpty()).forEach(examples::add);
        }
        List<String> texts = new ArrayList<>();
        texts.add(name);
        texts.addAll(examples);

        String color = body.color() != null ? body.color()
                : CategoryPalette.next(categories.list(userId).stream().map(c -> c.color()).toList());

        var emb = models.embed(texts);  // name first, then examples
        long id = categories.create(userId, name, color, emb.first(), emb.model());
        for (int i = 1; i < texts.size(); i++) {
            categories.addExample(userId, id, texts.get(i), emb.vectors().get(i), emb.model(),
                    ExampleSource.SEED, null);
        }
        return id;
    }

    @Transactional
    public void update(long userId, long categoryId, UpdateCategory body) {
        requireOwned(userId, categoryId);
        if (body.name() != null && !body.name().isBlank()) {
            String name = body.name().trim();
            requireFreeName(userId, name, categoryId);
            var emb = models.embed(List.of(name));
            categories.rename(userId, categoryId, name, emb.first(), emb.model());
        }
        if (body.color() != null) {
            categories.setColor(userId, categoryId, body.color());
        }
    }

    @Transactional
    public void delete(long userId, long categoryId) {
        if (!categories.delete(userId, categoryId)) {
            throw new NotFoundException("Category", categoryId);
        }
    }

    @Transactional
    public long addExample(long userId, long categoryId, String phrase) {
        requireOwned(userId, categoryId);
        String text = phrase.trim();
        var emb = models.embed(List.of(text));
        return categories.addExample(userId, categoryId, text, emb.first(), emb.model(), ExampleSource.SEED, null);
    }

    @Transactional
    public void deleteExample(long userId, long exampleId) {
        if (!categories.deleteExample(userId, exampleId)) {
            throw new NotFoundException("Example", exampleId);
        }
    }

    public void requireOwned(long userId, long categoryId) {
        if (!categories.belongsTo(userId, categoryId)) {
            throw new NotFoundException("Category", categoryId);
        }
    }

    private void requireFreeName(long userId, String name, Long exceptId) {
        if (categories.nameTaken(userId, name, exceptId)) {
            throw new ConflictException("You already have a category called '" + name + "'");
        }
    }
}
