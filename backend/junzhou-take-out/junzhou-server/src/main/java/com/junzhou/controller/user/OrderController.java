package com.junzhou.controller.user;

import com.junzhou.dto.OrdersPaymentDTO;
import com.junzhou.dto.OrdersSubmitDTO;
import com.junzhou.result.PageResult;
import com.junzhou.result.Result;
import com.junzhou.service.OrderService;
import com.junzhou.vo.OrderPaymentVO;
import com.junzhou.vo.OrderSubmitVO;
import com.junzhou.vo.OrderVO;
import com.junzhou.vo.OrderQuoteVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户端订单接口
 */
@RestController("userOrderController")
@RequestMapping("/user/order")
@Tag(name = "用户端订单接口")
@Slf4j
public class OrderController {

    @Autowired
    private OrderService orderService;

    @GetMapping("/queryOrdersCheckStatus")
    @Operation(summary = "查询当前用户的退款相关订单")
    public Result<PageResult> refundHistory(@RequestParam(defaultValue="1") int page,
                                          @RequestParam(defaultValue="10") int pageSize,
                                          @RequestParam(defaultValue="2") Integer payStatus) {
        if(!Integer.valueOf(2).equals(payStatus)) throw new com.junzhou.exception.OrderBusinessException("退款筛选参数错误");
        return Result.success(orderService.refundHistory(page,pageSize));
    }

    @GetMapping("/quote")
    @Operation(summary = "获取当前用户购物车的结算报价")
    public Result<OrderQuoteVO> quote(@RequestParam(required = false) String fulfillmentType,
        @RequestParam(required = false) Long couponId, @RequestParam(defaultValue="0") long points,
        @RequestParam(defaultValue="false") boolean useBalance) {
        return Result.success(orderService.quote(fulfillmentType,couponId,points,useBalance));
    }

    /**
     * 分页查询当前用户的历史订单
     * @param page 页码
     * @param pageSize 每页记录数
     * @param status 订单状态
     * @return 历史订单分页结果
     */
    @GetMapping("/historyOrders")
    @Operation(summary = "分页查询当前用户历史订单")
    public Result<PageResult> historyOrders(@RequestParam(defaultValue = "1") int page,
                                           @RequestParam(defaultValue = "10") int pageSize,
                                           @RequestParam(required = false) Integer status) {
        log.info("历史订单分页查询：page={}, pageSize={}, status={}", page, pageSize, status);
        PageResult pageResult = orderService.historyOrders(page, pageSize, status);
        return Result.success(pageResult);
    }

    /**
     * 查询当前用户的订单详情
     * @param id 订单id
     * @return 订单和订单明细
     */
    @GetMapping("/orderDetail/{id}")
    @Operation(summary = "查询当前用户订单详情")
    public Result<OrderVO> orderDetail(@PathVariable Long id) {
        log.info("查询当前用户订单详情：{}", id);
        OrderVO orderVO = orderService.userOrderDetail(id);
        return Result.success(orderVO);
    }

    /**
     * 用户取消订单
     * @param id 订单id
     * @return 操作结果
     */
    @PutMapping("/cancel/{id}")
    @Operation(summary = "用户取消订单")
    public Result<Void> cancel(@PathVariable Long id) {
        log.info("用户取消订单：{}", id);
        orderService.userCancelById(id);
        return Result.success();
    }

    /**
     * 再来一单，将历史订单商品加入购物车
     * @param id 订单id
     * @return 操作结果
     */
    @PostMapping("/repetition/{id}")
    @Operation(summary = "再来一单，将历史订单商品加入购物车")
    public Result<Void> repetition(@PathVariable Long id) {
        log.info("再来一单：{}", id);
        orderService.repetition(id);
        return Result.success();
    }

    /**
     * 用户下单
     * @param ordersSubmitDTO 订单提交信息
     * @return 订单提交结果
     */
    @PostMapping("/submit")
    @Operation(summary = "用户下单")
    public Result<OrderSubmitVO> submit(@RequestBody OrdersSubmitDTO ordersSubmitDTO) {
        log.info("用户端订单提交：{}", ordersSubmitDTO);
        OrderSubmitVO orderSubmitVO = orderService.orderSubmit(ordersSubmitDTO);
        return Result.success(orderSubmitVO);
    }

    /**
     * 订单支付，生成微信预支付交易单
     * @param ordersPaymentDTO 订单支付信息
     * @return 小程序调起支付所需的参数
     * @throws Exception 微信支付调用异常
     */
    @PutMapping("/payment")
    @Operation(summary = "订单支付")
    public Result<OrderPaymentVO> payment(@RequestBody OrdersPaymentDTO ordersPaymentDTO) throws Exception {
        log.info("订单支付：{}", ordersPaymentDTO);
        OrderPaymentVO orderPaymentVO = orderService.payment(ordersPaymentDTO);
        return Result.success(orderPaymentVO);
    }

    @PostMapping("/{id}/payment/confirm")
    @Operation(summary = "主动核查当前用户订单支付结果")
    public Result<OrderVO> confirmPayment(@PathVariable Long id) {
        return Result.success(orderService.confirmPayment(id));
    }

    /**
     * 用户催单，仅访问本人当前门店订单
     * @param id 订单id
     * @return 操作结果
     */
    @GetMapping("/reminder/{id}")
    @Operation(summary = "用户催单")
    public Result reminder(@PathVariable("id") Long id){
        orderService.reminder(id);
        return Result.success();

    }
}
