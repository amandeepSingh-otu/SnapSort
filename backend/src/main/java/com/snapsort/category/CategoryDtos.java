package com.snapsort.category;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Request and response bodies for /api/categories. */
public final class CategoryDtos {

    private CategoryDtos() {
    }

    static final String COLOR = "^#[0-9a-fA-F]{6}$";
    static final String COLOR_MESSAGE = "must be a hex color like #4f7cff";

    public record CategoryView(long id, String name, String color, int exampleCount) {
    }

    public record ExampleView(long id, long categoryId, String phrase, String source) {
    }

    public record CategoryList(List<CategoryView> categories, List<ExampleView> examples) {
    }

    public record CreateCategory(
            @NotBlank @Size(max = 60) String name,
            @Pattern(regexp = COLOR, message = COLOR_MESSAGE) String color,
            @Size(max = 50) List<@NotBlank @Size(max = 120) String> examples) {
    }

    public record UpdateCategory(
            @Size(min = 1, max = 60) String name,
            @Pattern(regexp = COLOR, message = COLOR_MESSAGE) String color) {
    }

    public record CreateExample(@NotBlank @Size(max = 120) String phrase) {
    }

    public record Created(long id) {
    }
}
