package com.snapsort.category;

import com.snapsort.config.AppProperties;
import org.springframework.stereotype.Component;

/** Few-shot categorization: nearest example, falling back to category names for brand-new users. */
@Component
public class Classifier {

    /**
     * @param categoryId   best category, or null if the user has no categories at all
     * @param similarity   cosine similarity of the best match, or null
     * @param needsReview  true if the match is below the threshold (or there is none)
     * @param exampleCount how many examples the user had when this was predicted (for the learning curve)
     */
    public record Prediction(Long categoryId, Double similarity, boolean needsReview, int exampleCount) {
    }

    private final CategoryRepository categories;
    private final double threshold;

    public Classifier(CategoryRepository categories, AppProperties props) {
        this.categories = categories;
        this.threshold = props.classification().similarityThreshold();
    }

    public Prediction classify(long userId, float[] itemVector) {
        int count = categories.exampleCount(userId);
        var match = count > 0
                ? categories.nearestExample(userId, itemVector)
                : categories.nearestName(userId, itemVector);
        if (match.isEmpty()) {
            return new Prediction(null, null, true, count);
        }
        var m = match.get();
        return new Prediction(m.categoryId(), m.similarity(), m.similarity() < threshold, count);
    }
}
