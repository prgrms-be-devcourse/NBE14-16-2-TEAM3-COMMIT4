-- 직군은 계속 늘어나므로 허용 값을 DB CHECK가 아니라 Java enum으로 관리한다.
ALTER TABLE career_profile_job_categories DROP CHECK ck_cp_job_categories;
ALTER TABLE normalized_document_job_categories DROP CHECK ck_nd_job_categories;
