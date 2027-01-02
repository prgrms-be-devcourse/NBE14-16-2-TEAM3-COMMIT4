package com.back.domain.posting.crawl;

import java.util.Map;
import org.springframework.beans.factory.BeanRegistrar;
import org.springframework.beans.factory.BeanRegistry;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;

/** 설정(app.crawl.greenhouse, app.crawl.lever, app.crawl.midas, app.crawl.workday, app.crawl.html. 파일은 crawl-companies.yml)에 적은 회사마다 수집기 빈을 하나씩 만든다. */
@Configuration(proxyBeanMethods = false)
@Import(AtsCollectors.Registrar.class)
class AtsCollectors {

    /**
     * 이름표 하나의 설정.
     *
     * @param company 저장할 회사 이름
     * @param linkPrefix 원문 링크가 모두 시작하는 앞부분. 그린하우스에서 회사 자체 채용 화면으로 연결할 때와 워크데이(꼭)만 적는다
     */
    record Board(String company, String linkPrefix) {}

    static class Registrar implements BeanRegistrar {

        @Override
        public void register(BeanRegistry registry, Environment env) {
            boards(env, "greenhouse")
                    .forEach((name, board) -> registry.registerBean(
                            "greenhouse-" + name,
                            GreenhouseCollector.class,
                            spec -> spec.supplier(context -> new GreenhouseCollector(
                                    name,
                                    board.company(),
                                    board.linkPrefix() != null
                                            ? board.linkPrefix()
                                            : "https://job-boards.greenhouse.io/" + name + "/jobs/",
                                    context.bean(ObjectMapper.class)))));
            boards(env, "lever")
                    .forEach((name, board) -> registry.registerBean(
                            "lever-" + name,
                            LeverCollector.class,
                            spec -> spec.supplier(context -> new LeverCollector(
                                    name,
                                    board.company(),
                                    "https://jobs.lever.co/" + name + "/",
                                    context.bean(ObjectMapper.class)))));
            boards(env, "midas")
                    .forEach((name, board) -> registry.registerBean(
                            "midas-" + name,
                            MidasCollector.class,
                            spec -> spec.supplier(context ->
                                    new MidasCollector(name, board.company(), context.bean(ObjectMapper.class)))));
            boards(env, "workday")
                    .forEach((name, board) -> registry.registerBean(
                            "workday-" + name,
                            WorkdayCollector.class,
                            spec -> spec.supplier(context -> new WorkdayCollector(
                                    name, board.company(), board.linkPrefix(), context.bean(ObjectMapper.class)))));
            Binder.get(env)
                    .bind("app.crawl.html", Bindable.mapOf(String.class, HtmlCollector.Site.class))
                    .orElseGet(Map::of)
                    .forEach((name, site) -> registry.registerBean(
                            "html-" + name,
                            HtmlCollector.class,
                            spec -> spec.supplier(
                                    context -> new HtmlCollector(name, site, context.bean(ObjectMapper.class)))));
        }

        private static Map<String, Board> boards(Environment env, String system) {
            return Binder.get(env)
                    .bind("app.crawl." + system, Bindable.mapOf(String.class, Board.class))
                    .orElseGet(Map::of);
        }
    }
}
