import React from "react";
import { Routes, Route } from "react-router-dom";
import PrivateRoute from "./PrivateRoute";

import RootLayout from "../components/layout/RootLayout";

import MainPage from "../pages/main/MainPage";

import LoginPage from "../pages/user/LoginPage";
import RecipeListPage from "../pages/recipe/RecipeListPage";
import RecipeFormPage from "../pages/recipe/RecipeFormPage";
import RecipeDetailPage from "../pages/recipe/RecipeDetailPage";

import NotFoundPage from "../pages/common/NotFoundPage";

function AppRouter() {
  return (
    <Routes>
      <Route element={<RootLayout />}>
        {/* 메인 */}
        <Route path="/" element={<MainPage />} />
        <Route path="/main" element={<MainPage />} />

        {/* 레시피 */}
        <Route path="/recipes">
          <Route path="list" element={<RecipeListPage />} /> {/* 리스트 */}
          <Route element={<PrivateRoute />}>
            <Route path="write" element={<RecipeFormPage />} /> {/* 등록 */}
            <Route path="edit/:recipeId" element={<RecipeFormPage />} /> {/* 수정 */}
          </Route>
          <Route path="detail/:recipeId" element={<RecipeDetailPage />} /> {/* 상세 */}
        </Route>


      </Route>

      {/* 로그인 */}
      <Route path="/login" element={<LoginPage />} />

      {/* 404 페이지 */}
      <Route path="*" element={<NotFoundPage />} />
    </Routes>
  );
}

export default AppRouter;
