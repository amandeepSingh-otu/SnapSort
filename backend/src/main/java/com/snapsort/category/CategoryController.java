package com.snapsort.category;

import com.snapsort.category.CategoryDtos.CategoryList;
import com.snapsort.category.CategoryDtos.CreateCategory;
import com.snapsort.category.CategoryDtos.CreateExample;
import com.snapsort.category.CategoryDtos.Created;
import com.snapsort.category.CategoryDtos.UpdateCategory;
import com.snapsort.user.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class CategoryController {

    private final CategoryService service;

    public CategoryController(CategoryService service) {
        this.service = service;
    }

    @GetMapping("/categories")
    public CategoryList list(@CurrentUser long userId) {
        return service.list(userId);
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public Created create(@CurrentUser long userId,
                          @Valid @RequestBody CreateCategory body) {
        return new Created(service.create(userId, body));
    }

    @PatchMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@CurrentUser long userId, @PathVariable long id,
                       @Valid @RequestBody UpdateCategory body) {
        service.update(userId, id, body);
    }

    @DeleteMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@CurrentUser long userId, @PathVariable long id) {
        service.delete(userId, id);
    }

    @PostMapping("/categories/{id}/examples")
    @ResponseStatus(HttpStatus.CREATED)
    public Created addExample(@CurrentUser long userId, @PathVariable long id,
                              @Valid @RequestBody CreateExample body) {
        return new Created(service.addExample(userId, id, body.phrase()));
    }

    @DeleteMapping("/examples/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteExample(@CurrentUser long userId, @PathVariable long id) {
        service.deleteExample(userId, id);
    }
}
