package com.junzhou.controller.admin;
import com.junzhou.security.*;

import com.junzhou.context.BaseContext;
import com.junzhou.dto.EmployeeDTO;
import com.junzhou.dto.EmployeeLoginDTO;
import com.junzhou.dto.EmployeePageQueryDTO;
import com.junzhou.dto.PasswordEditDTO;
import com.junzhou.entity.Employee;
import com.junzhou.result.PageResult;
import com.junzhou.result.Result;
import com.junzhou.service.EmployeeService;
import com.junzhou.service.AdminSessionService;
import com.junzhou.vo.EmployeeLoginVO;
import io.swagger.v3.oas.annotations.Operation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 员工管理
 */
@RestController
@RequestMapping("/admin/employee")
@Slf4j
public class EmployeeController {

    @Autowired
    private EmployeeService employeeService;
    @Autowired(required = false)
    private com.junzhou.platform.PlatformAuthService platformAuth;
    @Autowired
    private AdminSessionService adminSessionService;

    @Autowired private com.junzhou.service.LoginCaptchaService captcha;
    @Autowired private com.junzhou.ratelimit.LoginAttemptGuard loginAttemptGuard;

    @GetMapping("/captcha")
    @RequireActions({})
    public Result<String> captcha(HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return Result.success(captcha.create(request.getSession()));
    }

    /**
     * 登录
     *
     * @param employeeLoginDTO
     * @return
     */
    @PostMapping("/login")
    public Result<EmployeeLoginVO> login(@RequestBody EmployeeLoginDTO employeeLoginDTO, HttpServletRequest request) {
        EmployeeLoginVO employeeLoginVO = loginAttemptGuard.login(employeeLoginDTO, request, () -> {
            captcha.verify(request.getSession(false), employeeLoginDTO.getCaptcha());
            EmployeeLoginVO platform = platformAuth == null ? null :
                com.junzhou.ratelimit.LoginAttemptGuard.platform(() -> platformAuth.loginIfPlatform(employeeLoginDTO));
            return platform == null ? employeeService.loginWithSession(employeeLoginDTO) : platform;
        });
        log.info("员工登录成功，employeeId={}", employeeLoginVO.getId());
        return Result.success(employeeLoginVO);
    }

    /**
     * 退出
     *
     * @return
     */
    @PostMapping("/logout")
    @RequireActions({})
    public Result<String> logout(HttpServletRequest request) {
        adminSessionService.logout((String) request.getAttribute(AdminSessionService.SESSION_ATTRIBUTE), BaseContext.getCurrentId());
        return Result.success();
    }

    @PutMapping("/editPassword")
    @Operation(summary = "修改当前登录员工密码")
    @RequireActions({})
    public Result<Void> editPassword(@RequestBody PasswordEditDTO passwordEditDTO) {
        employeeService.editPassword(passwordEditDTO);
        return Result.success();
    }

    @PostMapping
    @Operation(summary = "新增员工")
    @RequireActions({PermissionAction.EMPLOYEE_CREATE})
    public Result save(@RequestBody EmployeeDTO employeeDTO) {
        log.info("新增员工：{}",employeeDTO);
        employeeService.save(employeeDTO);
        return Result.success();
    }

    @GetMapping("/page")
    @Operation(summary = "员工分页查询")
    @RequireActions({PermissionAction.EMPLOYEE_READ})
    public Result<PageResult> page(EmployeePageQueryDTO employeePageQueryDTO){
        log.info("员工分页查询，参数为：{}",employeePageQueryDTO);
        PageResult pageResult = employeeService.pageQuery(employeePageQueryDTO);
        return Result.success(pageResult);
    }

    @PostMapping("/status/{status}")
    @Operation(summary = "启用禁用员工账号")
    @RequireActions({PermissionAction.EMPLOYEE_STATUS})
    public Result startOrStop(@PathVariable Integer status,Long id) {
        log.info("启用禁用员工账号：{}{}",status,id);
        employeeService.startOrStop(status,id);
        return Result.success();
    }

    @GetMapping("/{id}")
    @Operation(summary = "根据id查询员工信息")
    @RequireActions({PermissionAction.EMPLOYEE_READ})
    public Result<Employee> getById(@PathVariable Long id) {
        log.info("根据id查询员工信息:{}",id);
        Employee employee = employeeService.getById(id);
        return Result.success(employee);
    }

    @PutMapping
    @Operation(summary = "编辑员工信息")
    @RequireActions({PermissionAction.EMPLOYEE_UPDATE})
    public Result update(@RequestBody EmployeeDTO employeeDTO){
        log.info("编辑员工信息:{}",employeeDTO);
        employeeService.update(employeeDTO);
        return Result.success();
    }
}
