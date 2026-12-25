import type { ReactNode } from "react";

import styles from "./auth.module.css";

/** 로그인, 회원가입, 비밀번호 화면의 틀. 위쪽 메뉴 없이 왼쪽에 소개, 오른쪽에 양식을 둔다. */
export default function AuthLayout({ children }: { children: ReactNode }) {
  return (
    <div className="app-shell auth-layout">
      <section className="auth-brand">
        <div className="logo">
          <i aria-hidden="true">최</i>최최종
        </div>
        <h2>
          지원 준비는 꼼꼼하게,
          <br />
          일정은 <em>한눈에.</em>
        </h2>
        <ul>
          <li>
            <b>일정 관리</b>공고 마감, 코딩 테스트, 면접을 달력 하나에 모아요.
          </li>
          <li>
            <b>문서 버전 관리</b>이력서와 포트폴리오를 버전별로 보관하고 공고마다 붙여요.
          </li>
          <li>
            <b>맞춤 서류 분석</b>공고의 요건과 내 문서를 견줘 근거와 함께 알려 줘요.
          </li>
        </ul>
      </section>
      {/* <main>은 공용 CSS가 본문 너비와 여백을 정해 두어서 쓰지 않는다. */}
      <div className="auth-body" role="main">
        <div className={`card ${styles.card}`}>{children}</div>
      </div>
    </div>
  );
}
