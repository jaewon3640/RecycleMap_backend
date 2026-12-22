package com.example.RecycleProject.common.aop;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.aspectj.lang.annotation.*;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.UUID;

@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
/*
    @Aspect : 횡단관심사를 핵심 로직과 분리하여,
    한 곳에서 처리하기 위한 개념이 등장한다.

    부가 기능을 별도로 관리 -> Advice
    이 부가 기능을 어디에 적용할까? -> Pointcut
 */

public class LogAspect {

    private final LogTrace logTrace; // 별도로 만든 LogTrace 주입

    // 범위를 표현하기 위한 바구니
    // 모듈(auth, region, ...) 아래의 controller / service / repository 패키지를 모두 잡는다.
    // 패키지 이름이 바뀌면 컴파일 에러 없이 로그만 사라지므로 LogAspectTest 가 지킨다.
    @Pointcut("execution(* com.example.RecycleProject..controller..*.*(..)) || " +
            "execution(* com.example.RecycleProject..service..*.*(..)) || " +
            "execution(* com.example.RecycleProject..repository.*.*(..))")
    public void cut() {
    }

    /*
    // 메서드를 실행하기 전에 로그는?
    @Before("cut()")
    public void beforeLogController(JoinPoint joinPoint) {
        MethodSignature methodSignature = (MethodSignature) joinPoint.getSignature();
        Method method = methodSignature.getMethod();

        log.info("[AOP] 실행 메서드 : {}", method.getName());

        Object[] args = joinPoint.getArgs();
        //메서드에 들어가는 매개변수 배열을 읽어옴


        //매개변수 배열의 종류와 값을 출력
        for (Object arg : args) { // 12
            if (arg != null) {
                log.info("[AOP] Parameter: ({}) {}", arg.getClass().getSimpleName(),
                        arg);
            }
        }
    }

    //cut() 메서드가 종료되는 시점에 afterReturn() 메서드 실행
    //@AfterReturning 어노테이션의 returning 값과 afterReturn 매개변수 obj의 이름이 같아야 함
    @AfterReturning(value = "cut()", returning = "returnObj")
    public void afterLog(JoinPoint joinPoint, Object returnObj) {
        log.info("[AOP] 종료 메서드: {}", joinPoint.getSignature().getName()); // 15
        log.info("[AOP] Return Value: {}", returnObj); //
    }

     */

    @Around("cut()")
    public Object execute(ProceedingJoinPoint joinPoint) throws Throwable {
        TraceStatus status = null;
        try {
            // 직접 UUID를 만들지 않고, logTrace에게 맡긴다.
            // logTrace가 ThreadLocal을 보고 ID를 유지할지, 레벨을 높일지 결정합니다.
            status = logTrace.begin(joinPoint.getSignature().toShortString());

            Object result = joinPoint.proceed();

            logTrace.end(status);
            return result;
        } catch (Exception e) {
            logTrace.exception(status, e);
            throw e;
        }
    }
}


