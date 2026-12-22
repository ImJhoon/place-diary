package com.ImJhoon.placeDiary;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;

@OpenAPIDefinition(info = @Info(title = "Place Diary API", version = "v1", description = "현재 구현한 API를 직접 실행할 수 있습니다. 인증 API를 테스트할 때 GET /api/v1/auth/csrf를 먼저 호출하고 "
        + "토큰을 POST 요청의 X-CSRF-TOKEN 헤더에 넣으세요."))
@SpringBootApplication
public class PlaceDiaryApplication {

    public static void main(String[] args) {
        SpringApplication.run(PlaceDiaryApplication.class, args);
    }

}
