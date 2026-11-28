package com.cookmate.cookmate_web.domain.recipe.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

public final class RecipeWriteDTO {
    private RecipeWriteDTO() {
    }

    public record Row(Long id, String title, String dish, String content, Integer time,
                      String difficulty, String category, String status, String open, Long group) {
        public Values values() {
            return new Values(title, dish, content, time, difficulty, category, status, open, group);
        }
    }

    public record Values(String title, String dish, String content, Integer time,
                         String difficulty, String category, String status, String open, Long group) {
    }

    public record Ingredient(Long id, String name, String amount, String unit, Integer order) {
    }

    public record Step(Long id, Integer order, String content, Long group) {
    }

    public record TagLink(Long tagSn, String deleted) {
    }

    @Getter
    @AllArgsConstructor
    public static class Parent {
        @Setter
        private Long id;
        private final String recipeId;
        private final Long actor;
        private final Values values;
    }

    @Getter
    @AllArgsConstructor
    public static class Child<T> {
        @Setter
        private Long id;
        private final Long recipeSn;
        private final T values;
    }
}
