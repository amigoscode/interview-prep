package com.amigoscode.interview.category;

import com.amigoscode.interview.config.CacheConfig;
import com.amigoscode.interview.exception.ConflictException;
import com.amigoscode.interview.exception.ResourceNotFoundException;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class CategoryService {

    private final CategoryRepository categoryRepository;

    public CategoryService(CategoryRepository categoryRepository) {
        this.categoryRepository = categoryRepository;
    }

    public List<Category> getAllCategories() {
        return categoryRepository.findAll(Sort.by("name"));
    }

    public Category getCategoryById(Long id) {
        return categoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category", id));
    }

    @Transactional
    public Category createCategory(CategoryRequest request) {
        String name = request.name().trim();
        if (categoryRepository.existsByNameIgnoreCase(name)) {
            throw new ConflictException("A category named '" + name + "' already exists");
        }
        return categoryRepository.save(new Category(name, request.description()));
    }

    // Cached books embed their categories, so renaming one evicts them.
    @Transactional
    @CacheEvict(cacheNames = {CacheConfig.BOOK, CacheConfig.BOOKS}, allEntries = true)
    public Category updateCategory(Long id, CategoryRequest request) {
        Category category = getCategoryById(id);
        String name = request.name().trim();
        if (categoryRepository.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw new ConflictException("A category named '" + name + "' already exists");
        }
        category.setName(name);
        category.setDescription(request.description());
        return category;
    }

    /**
     * Deleting a category takes it off every book first. Book owns the join table, so the rows are
     * removed from the book side; the books themselves stay.
     */
    @Transactional
    @CacheEvict(cacheNames = {CacheConfig.BOOK, CacheConfig.BOOKS}, allEntries = true)
    public void deleteCategory(Long id) {
        Category category = getCategoryById(id);
        category.getBooks().forEach(book -> book.getCategories().remove(category));
        categoryRepository.delete(category);
    }

}
