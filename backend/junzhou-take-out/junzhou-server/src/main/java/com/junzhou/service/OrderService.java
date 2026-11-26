package com.junzhou.service;

import com.junzhou.dto.OrdersCancelDTO;
import com.junzhou.dto.OrdersConfirmDTO;
import com.junzhou.dto.OrdersPageQueryDTO;
import com.junzhou.dto.OrdersPaymentDTO;
import com.junzhou.dto.OrdersRejectionDTO;
import com.junzhou.dto.OrdersSubmitDTO;
import com.junzhou.result.PageResult;
import com.junzhou.vo.OrderPaymentVO;
import com.junzhou.vo.OrderStatisticsVO;
import com.junzhou.vo.OrderSubmitVO;
import com.junzhou.vo.OrderVO;
import com.junzhou.vo.OrderQuoteVO;

/**
 * 订单业务接口
 */
public interface OrderService {
    /**
     * 发起订单退款或返回已有的退款处理结果。
     *
     * Read-only quotation for the authenticated user's cart.
     */
    void refund(Long id,String reason);
    /** 按当前门店、购物车和履约参数计算订单报价。 */
    OrderQuoteVO quote();
    /** 按当前门店、购物车和履约参数计算订单报价。 */
    OrderQuoteVO quote(String fulfillmentType);
    /** 按当前门店、购物车和履约参数计算订单报价。 */
    default OrderQuoteVO quote(String type,Long couponId,long points,boolean useBalance) { return quote(type); }

    /**
     * 用户下单
     * @param ordersSubmitDTO 订单提交信息
     * @return 订单提交结果
     */
    OrderSubmitVO orderSubmit(OrdersSubmitDTO ordersSubmitDTO);

    /**
     * 订单支付，生成微信预支付交易单
     * @param ordersPaymentDTO 订单支付信息
     * @return 小程序调起支付所需的参数
     * @throws Exception 微信支付调用异常
     */
    OrderPaymentVO payment(OrdersPaymentDTO ordersPaymentDTO) throws Exception;

    /** 核查本人当前门店订单的微信支付结果，返回已持久化的状态。 */
    OrderVO confirmPayment(Long id);

    /**
     * 分页查询当前用户退款相关订单（处理中、成功、异常及历史待核验）
     */
    PageResult refundHistory(int page,int pageSize);

    /**
     * 分页查询当前用户的历史订单
     * @param page 页码
     * @param pageSize 每页记录数
     * @param status 订单状态，不传时查询全部状态
     * @return 历史订单分页结果
     */
    PageResult historyOrders(int page, int pageSize, Integer status);

    /**
     * 查询当前用户的订单详情
     * @param id 订单id
     * @return 订单和订单明细
     */
    OrderVO userOrderDetail(Long id);

    /**
     * 用户取消订单，已支付订单同时申请退款
     * @param id 订单id
     */
    void userCancelById(Long id);

    /**
     * 再来一单，将历史订单中的商品加入当前用户购物车
     * @param id 订单id
     */
    void repetition(Long id);

    /**
     * 商家端订单条件分页查询
     * @param ordersPageQueryDTO 订单查询条件
     * @return 订单分页结果
     */
    PageResult conditionSearch(OrdersPageQueryDTO ordersPageQueryDTO);

    /**
     * 统计待接单、待派送和派送中的订单数量
     * @return 各状态订单数量
     */
    OrderStatisticsVO statistics();

    /**
     * 商家查询订单详情
     * @param id 订单id
     * @return 订单和订单明细
     */
    OrderVO details(Long id);

    /**
     * 商家接单
     * @param ordersConfirmDTO 接单信息
     */
    void confirm(OrdersConfirmDTO ordersConfirmDTO);

    /**
     * 商家拒单，已支付订单同时申请退款
     * @param ordersRejectionDTO 拒单信息
     */
    void rejection(OrdersRejectionDTO ordersRejectionDTO);

    /**
     * 商家取消订单，已支付订单同时申请退款
     * @param ordersCancelDTO 订单取消信息
     */
    void cancel(OrdersCancelDTO ordersCancelDTO);

    /**
     * 派送订单
     * @param id 订单id
     */
    void delivery(Long id);

    /**
     * 完成订单，记录实际送达时间
     * @param id 订单id
     */
    void complete(Long id);

    /**
     * 用户催单，向商家发送WebSocket消息
     * @param id 订单id
     */
    void reminder(Long id);

}
