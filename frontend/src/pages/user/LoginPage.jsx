import { useState } from "react";
import { Link, Navigate, useNavigate } from "react-router-dom";
import toast from "react-hot-toast";
import { loginApi } from "../../api/userApi";
import { gfnError } from "../../utils/toastUtils";
import { useMessageStore } from "../../stores/useMessageStore";
import FormInput from "../../components/regist/FormInput";
import useUserStore from "../../stores/useUserStore";
import logo from "../../assets/common/Logo.png";

function LoginPage() {
  const [loginId, setLoginId] = useState("");
  const [pswd, setPswd] = useState("");
  const [isSubmitting, setSubmitting] = useState(false);
  const navigate = useNavigate();
  const login = useUserStore((state) => state.login);
  const isInitialized = useUserStore((state) => state.isInitialized);
  const isLoggedIn = useUserStore((state) => state.isLoggedIn);

  if (isInitialized && isLoggedIn) return <Navigate to="/main" replace />;

  const handleLogin = async (e) => {
    e.preventDefault();

    if (!isInitialized || isSubmitting) return;

    if (!loginId.trim() || !pswd) {
      gfnError("아이디와 비밀번호를 입력해 주세요.");
      return;
    }

    setSubmitting(true);
    try {
      const data = await loginApi({ loginId, pswd, keepLoggedIn: false });
      login(data);
      const name = data.nickname || data.userNm || "회원";
      const message = useMessageStore.getState().getMsgText("login.success", name);
      toast.success(message || `${name}님, 로그인했습니다.`);
      navigate("/main", { replace: true });
    } catch (error) {
      if (error.response?.status === 401) {
        gfnError("아이디 또는 비밀번호가 올바르지 않습니다.");
      } else if (error.response?.status === 403) {
        gfnError("로그인 요청을 확인하지 못했습니다. 다시 시도해 주세요.");
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="bg-gray-50/50 dark:bg-zinc-900 min-h-screen flex flex-col items-center justify-center p-4 relative font-body text-gray-800 dark:text-gray-200">

      <div className="w-full max-w-[460px]">
        {/* 로고 영역 */}
        <div className="text-center mb-10">
          <Link to="/main" className="inline-flex items-center justify-center group decoration-transparent">
            <img
              src={logo}
              alt="CookMate Logo"
              className="h-14 w-auto object-contain"
            />
          </Link>
        </div>

        {/* 폼 컨테이너 */}
        <div className="bg-white dark:bg-zinc-800 rounded-xl shadow-sm border border-gray-200 dark:border-zinc-700 p-8 sm:p-10">
          <form className="space-y-4" onSubmit={handleLogin}>
            <FormInput
              label="아이디"
              placeholder="아이디를 입력하세요"
              type="text"
              value={loginId}
              onChange={(e) => setLoginId(e.target.value)}
              autoComplete="username"
            />
            <FormInput
              label="비밀번호"
              placeholder="비밀번호를 입력하세요"
              type="password"
              value={pswd}
              onChange={(e) => setPswd(e.target.value)}
              autoComplete="current-password"
            />
            <button
              className="w-full py-4 bg-primary hover:bg-primary/90 text-white text-base font-bold rounded-2xl shadow-md shadow-primary/20 hover:scale-[1.01] active:scale-[0.99] transition-all mt-2"
              type="submit"
              disabled={!isInitialized || isSubmitting}
            >
              {isSubmitting ? "로그인 중…" : "로그인"}
            </button>
          </form>

        </div>

        {/* 푸터 영역 */}
        <footer className="mt-8 text-center">
          <div className="flex justify-center gap-3 text-xs text-gray-500 dark:text-gray-400 mb-2">
            <Link className="hover:underline" to="#">이용약관</Link>
            <span className="text-gray-300 dark:text-gray-600">|</span>
            <Link className="font-bold text-gray-700 dark:text-gray-300 hover:underline" to="#">개인정보처리방침</Link>
            <span className="text-gray-300 dark:text-gray-600">|</span>
            <Link className="hover:underline" to="#">책임의 한계와 법적고지</Link>
            <span className="text-gray-300 dark:text-gray-600">|</span>
            <Link className="hover:underline" to="#">회원정보 고객센터</Link>
          </div>
          <p className="text-xs text-gray-500 dark:text-gray-500">
            Copyright © <strong className="text-gray-600 dark:text-gray-400 font-bold">CookMate</strong> Corp. All Rights Reserved.
          </p>
        </footer>
      </div>
    </div>
  );
}

export default LoginPage;
