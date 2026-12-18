package com.flowcortex.trend.taxonomy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.trend.taxonomy.AdminTrendTaxonomyController.CategoryCreateRequest;
import com.flowcortex.trend.taxonomy.AdminTrendTaxonomyController.CategoryOrderRequest;
import com.flowcortex.trend.taxonomy.AdminTrendTaxonomyController.CategoryUpdateRequest;
import com.flowcortex.trend.taxonomy.AdminTrendTaxonomyController.TagCreateRequest;
import com.flowcortex.trend.taxonomy.AdminTrendTaxonomyController.TagOrderRequest;
import com.flowcortex.trend.taxonomy.AdminTrendTaxonomyController.TagUpdateRequest;
import com.flowcortex.trend.taxonomy.TaxonomyService.CategoryView;
import com.flowcortex.trend.taxonomy.TaxonomyService.TagView;
import com.flowcortex.trend.taxonomy.TaxonomyService.TaxonomyView;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AdminTrendTaxonomyControllerTest {

    private TaxonomyService service;
    private AdminTrendTaxonomyController controller;

    @BeforeEach
    void setUp() {
        service = mock(TaxonomyService.class);
        controller = new AdminTrendTaxonomyController(service);
    }

    @Test
    void categoryEndpointsStripInputAndDelegateToService() {
        CategoryView cat = new CategoryView("tech", "Cong nghe", "Tech", 0, true, 0);
        TaxonomyView view = new TaxonomyView(List.of(cat), List.of());
        when(service.list()).thenReturn(view);
        when(service.createCategory("Cong nghe", "Tech")).thenReturn(cat);
        when(service.updateCategory("tech", "Moi", null, false)).thenReturn(cat);
        when(service.reorderCategories(List.of("tech"))).thenReturn(List.of(cat));

        assertThat(controller.list()).isEqualTo(view);
        var created = controller.createCategory(new CategoryCreateRequest("  Cong nghe ", " Tech  "));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isEqualTo(cat);

        assertThat(controller.updateCategory("tech", new CategoryUpdateRequest(" Moi ", null, false)))
                .isEqualTo(cat);
        assertThat(controller.reorderCategories(new CategoryOrderRequest(List.of("tech")))).containsExactly(cat);

        var deleted = controller.deleteCategory("tech");
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(service).deleteCategory("tech");
    }

    @Test
    void tagEndpointsStripInputAndDelegateToService() {
        UUID tagId = UUID.randomUUID();
        TagView tag = new TagView(tagId, "AI", "AI", 0, true, 0);
        when(service.createTag("AI", "AI")).thenReturn(tag);
        when(service.updateTag(tagId, null, "GenAI", true)).thenReturn(tag);
        when(service.reorderTags(List.of(tagId))).thenReturn(List.of(tag));

        var created = controller.createTag(new TagCreateRequest(" AI ", " AI "));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isEqualTo(tag);

        assertThat(controller.updateTag(tagId, new TagUpdateRequest(null, " GenAI ", true))).isEqualTo(tag);
        assertThat(controller.reorderTags(new TagOrderRequest(List.of(tagId)))).containsExactly(tag);

        var deleted = controller.deleteTag(tagId);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(service).deleteTag(tagId);
    }
}
