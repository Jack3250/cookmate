import React from "react";
import { useNavigate } from "react-router-dom";

/**
 * 사이드바 레시피 검색창 컴포넌트
 */
function SearchBar() {
  const navigate = useNavigate();

  const handleSearch = (event) => {
    event.preventDefault();
    const keyword = new FormData(event.currentTarget).get("keyword").trim();
    const params = new URLSearchParams();
    if (keyword) params.set("searchKeyword", keyword);
    navigate({ pathname: "/recipes/list", search: params.toString() });
  };

  return (
    <form className="relative" onSubmit={handleSearch}>
      <input
        className="w-full pl-3 pr-10 py-2 border border-border-light dark:border-border-dark rounded bg-surface-light dark:bg-surface-dark text-sm focus:ring-1 focus:ring-primary focus:border-primary"
        placeholder="레시피 검색..."
        type="text"
        name="keyword"
        aria-label="레시피 검색"
      />
      <button type="submit" aria-label="레시피 검색 실행" className="absolute right-2 top-1/2 -translate-y-1/2 text-primary flex items-center justify-center">
        <span className="material-icons text-lg">search</span>
      </button>
    </form>
  );
}

export default SearchBar;
