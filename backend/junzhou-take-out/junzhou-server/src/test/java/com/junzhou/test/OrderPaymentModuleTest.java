package com.junzhou.test;
import com.junzhou.entity.Orders;
import java.time.LocalDateTime;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.github.pagehelper.PageInterceptor;
import com.junzhou.config.WebMvcConfiguration;
import com.junzhou.constant.JwtClaimsConstant;
import com.junzhou.context.BaseContext;
import com.junzhou.context.RequestScope;
import com.junzhou.controller.user.MockPaymentController;
import com.junzhou.controller.user.OrderController;
import com.junzhou.dto.OrdersSubmitDTO;
import com.junzhou.dto.OrdersPaymentDTO;
import com.junzhou.handler.GlobalExceptionHandler;
import com.junzhou.interceptor.JwtTokenAdminInterceptor;
import com.junzhou.mapper.AdminSessionMapper;
import com.junzhou.mapper.EmployeeMapper;
import com.junzhou.service.AdminSessionService;
import com.junzhou.interceptor.JwtTokenUserInterceptor;
import com.junzhou.mapper.*;
import com.junzhou.payment.MockPaymentGateway;
import com.junzhou.payment.MockPaymentGatewayImpl;
import com.junzhou.payment.PaymentChannelSettings;
import com.junzhou.properties.JwtProperties;
import com.junzhou.properties.WeChatProperties;
import com.junzhou.service.OrderService;
import com.junzhou.service.OrderPricingService;
import com.junzhou.service.PaymentLifecycleService;
import com.junzhou.service.PaymentRecoveryService;
import com.junzhou.service.RefundTransactionService;
import com.junzhou.service.WeChatNotificationService;
import com.junzhou.service.CartAccessService;
import com.junzhou.service.impl.ShoppingCartServiceImpl;
import com.junzhou.service.DeliveryRangeService;
import com.junzhou.service.impl.DeliveryRangeServiceImpl;
import com.junzhou.properties.ShopProperties;
import com.junzhou.service.impl.OrderServiceImpl;
import com.junzhou.utils.JwtUtil;
import com.junzhou.utils.WeChatPayUtil;
import com.junzhou.websocket.WebSocketServer;
import com.junzhou.test.support.PaymentTestSchema;
import com.junzhou.test.support.SignedWechatNotifications;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.annotations.Mapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.ClassPathMapperScanner;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.web.servlet.config.annotation.DelegatingWebMvcConfiguration;
import org.springframework.web.client.RestTemplate;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.junzhou.dto.ShoppingCartDTO;
import com.junzhou.service.ShoppingCartService;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real MVC, service, MyBatis and AES decryption; only the external payment call is replaced. */
class OrderPaymentModuleTest {
    private static final String API_KEY = "0123456789abcdef0123456789abcdef";
    private static final String JWT_SECRET = "order-payment-test-secret";
    private AnnotationConfigWebApplicationContext context;
    private JdbcTemplate jdbc;
    private MockMvc mvc;
    private int deliveryDistance = 1000;
    private MockRestServiceServer mapServer;
    private CountDownLatch deliveryEntered;
    private CountDownLatch deliveryContinue;
    @TempDir Path notificationKeys;
    private SignedWechatNotifications notificationSigner;

    @BeforeEach
    void setUp() {
        BaseContext.removeCurrentId(); RequestScope.clear();
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(com.junzhou.test.support.LegacyMvcScopeConfiguration.class, com.junzhou.test.support.DisabledRateLimitConfiguration.class);
        context.register(DelegatingWebMvcConfiguration.class, WebMvcConfiguration.class, OrderController.class, OrderServiceImpl.class, com.junzhou.service.impl.PickupServiceImpl.class,
                GlobalExceptionHandler.class, JwtTokenUserInterceptor.class, JwtTokenAdminInterceptor.class,
                PaymentTestConfiguration.class, WebSocketServer.class, com.junzhou.service.impl.AdminSessionServiceImpl.class, com.junzhou.service.impl.OrderPricingServiceImpl.class,
                com.junzhou.service.impl.CartAccessServiceImpl.class, ShoppingCartServiceImpl.class);
        context.register(PaymentChannelSettings.class, MockPaymentGatewayImpl.class, MockPaymentController.class);
        context.refresh();
        mapServer = MockRestServiceServer.bindTo(context.getBean(RestTemplate.class)).build();
        mapServer.expect(ExpectedCount.between(0, Integer.MAX_VALUE),
                org.springframework.test.web.client.match.MockRestRequestMatchers.anything()).andRespond(request -> {
            if (!request.getURI().getPath().contains("geocoding") && deliveryEntered != null) {
                deliveryEntered.countDown();
                try {
                    if (!deliveryContinue.await(15, TimeUnit.SECONDS)) throw new java.io.IOException("Delivery test gate timed out");
                } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new java.io.IOException(ex); }
            }
            String response = request.getURI().getPath().contains("geocoding")
                    ? "{\"status\":0,\"result\":{\"location\":{\"lat\":40,\"lng\":116}}}"
                    : "{\"status\":0,\"result\":{\"routes\":[{\"distance\":" + deliveryDistance + "}]}}";
            return org.springframework.test.web.client.response.MockRestResponseCreators
                    .withSuccess(response, MediaType.APPLICATION_JSON).createResponse(request);
        });
        jdbc = new JdbcTemplate(context.getBean(DataSource.class));
        jdbc.execute("create table employee (id bigint primary key, username varchar(32), password varchar(64), status int)");
        jdbc.execute("insert into employee values (1,'order-test-admin','fixture-hash',1)");
        jdbc.execute("create table admin_session (session_id varchar(36) primary key, employee_id bigint, expires_at bigint)");
        jdbc.execute("create table orders (id bigint auto_increment primary key, number varchar(50), "
                + "status int not null, user_id bigint not null, address_book_id bigint not null, "
                + "order_time timestamp not null, checkout_time timestamp, pay_method int not null, "
                + "pay_status int not null, amount decimal(10,2) not null, remark varchar(100), "
                + "user_name varchar(32), phone varchar(11), address varchar(255), consignee varchar(32), "
                + "cancel_reason varchar(255), rejection_reason varchar(255), cancel_time timestamp, "
                + "estimated_delivery_time timestamp, delivery_status int, delivery_time timestamp, "
                + "pack_amount int, tableware_number int, tableware_status int)");
        PaymentTestSchema.upgrade(jdbc);
        jdbc.execute("create table order_detail (id bigint auto_increment primary key, name varchar(32), "
                + "order_id bigint not null, dish_id bigint, setmeal_id bigint, dish_flavor varchar(50), "
                + "number int not null, amount decimal(10,2) not null, image varchar(255))");
        jdbc.execute("create table address_book (id bigint primary key, user_id bigint, "
                + "phone varchar(11), consignee varchar(32), detail varchar(200))");
        jdbc.execute("create table shopping_cart (id bigint primary key, user_id bigint, name varchar(100), "
                + "dish_id bigint, setmeal_id bigint, dish_flavor varchar(50), number int, "
                + "amount decimal(10,2), image varchar(255))");
        jdbc.execute("alter table shopping_cart modify id bigint auto_increment");
        jdbc.execute("alter table shopping_cart add create_time timestamp");
        jdbc.execute("create table dish (id bigint primary key, name varchar(100), price decimal(14,4), image varchar(255), status int)");
        jdbc.execute("create table setmeal (id bigint primary key, name varchar(100), price decimal(14,4), image varchar(255), status int)");
        jdbc.execute("create table setmeal_dish (id bigint auto_increment primary key, setmeal_id bigint, dish_id bigint, name varchar(100), price decimal(14,4), copies int)");
        jdbc.execute("insert into dish values (5,'当前菜品',12.50,'current-dish.png',1),(6,'其他用户菜品',20.00,'other.png',1)");
        jdbc.execute("insert into setmeal values (8,'当前套餐',30.00,'setmeal.png',1)");
        jdbc.execute("insert into setmeal_dish (setmeal_id,dish_id,name,price,copies) values (8,5,'当前菜品',12.50,2)");
        jdbc.execute("create table `user` (id bigint primary key, openid varchar(64))");
        jdbc.update("insert into `user` values (42, 'openid-42')");
        jdbc.update("insert into address_book values (101, 42, '13800000000', '张三', '测试路1号')");
        jdbc.execute("alter table address_book add (province_name varchar(32), city_name varchar(32), district_name varchar(32))");
        jdbc.update("insert into shopping_cart (id, user_id, name, dish_id, number, amount) values "
                + "(1, 42, '测试菜品', 5, 2, 12.50), (2, 84, '其他用户菜品', 6, 1, 20.00)");
        jdbc.update("insert into orders (id, number, status, user_id, address_book_id, order_time, "
                + "pay_method, pay_status, amount, remark) values "
                + "(10, 'order-10', 1, 42, 101, '2026-10-14 12:00:00', 1, 0, 25.00, '保留备注')");
        jdbc.execute("alter table employee add tenant_id bigint default 1 not null");
        jdbc.execute("alter table shopping_cart add (tenant_id bigint default 1 not null, store_id bigint default 1 not null)");
        jdbc.execute("alter table dish add tenant_id bigint default 1 not null");
        jdbc.execute("alter table setmeal add tenant_id bigint default 1 not null");
        jdbc.execute("create table store_dish(tenant_id bigint,store_id bigint,dish_id bigint,on_sale int,sold_out int,override_price decimal(10,2))");
        jdbc.execute("insert into store_dish select tenant_id,1,id,1,0,null from dish");
        jdbc.execute("create table store_setmeal(tenant_id bigint,store_id bigint,setmeal_id bigint,on_sale int,sold_out int,override_price decimal(10,2))");
        jdbc.execute("insert into store_setmeal select tenant_id,1,id,1,0,null from setmeal");
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void orderSqlScopesReadsWritesChildrenRefundsAndStatistics() {
        jdbc.execute("insert into tenant(id,status) values(2,1)");
        jdbc.execute("insert into store(id,tenant_id,status) values(2,1,1),(3,2,1)");
        jdbc.execute("insert into orders(id,number,status,user_id,address_book_id,order_time,pay_method,pay_status,amount,tenant_id,store_id) values "
                + "(20,'store-a2',1,42,101,current_timestamp,1,0,25,1,2),(30,'tenant-b',1,42,101,current_timestamp,1,0,25,2,3),"
                + "(40,'other-user',1,84,101,current_timestamp,1,0,25,1,1),(50,'bad-store',1,42,101,current_timestamp,1,0,25,1,3)");
        jdbc.execute("insert into order_detail(id,name,order_id,number,amount) values(20,'snapshot',20,1,25),(10,'deleted product snapshot',10,1,25)");
        jdbc.execute("insert into refund_request(out_refund_no,order_id,out_trade_no,amount_fen,status,next_attempt_at,created_at,updated_at) values('refund-20',20,'store-a2',2500,'REQUESTED',current_timestamp,current_timestamp,current_timestamp)");
        OrderMapper orders=context.getBean(OrderMapper.class);
        OrderDetailMapper details=context.getBean(OrderDetailMapper.class);
        RefundRequestMapper refunds=context.getBean(RefundRequestMapper.class);
        RequestScope.set(new RequestScope(null,42L,1L,1L,java.util.Collections.emptySet()));
        assertNotNull(orders.getById(10L));
        for(long id:new long[]{20,30,40,50}) {
            assertNull(orders.getById(id)); assertNull(orders.getByIdForUpdate(id));
            orders.update(com.junzhou.entity.Orders.builder().id(id).status(6).build());
            assertEquals(1,jdbc.queryForObject("select status from orders where id=?",Integer.class,id));
        }
        assertEquals(1,orders.countByStatus(1));
        assertEquals(0,details.getByOrderId(20L).size());
        assertEquals("deleted product snapshot",details.getByOrderId(10L).get(0).getName());
        assertEquals(java.util.List.of(10L), details.getByOrderIds(java.util.List.of(10L, 20L, 30L, 40L, 50L))
                .stream().map(com.junzhou.entity.OrderDetail::getOrderId).toList());
        assertTrue(details.getByOrderIds(java.util.List.of()).isEmpty());
        com.junzhou.entity.OrderDetail own=new com.junzhou.entity.OrderDetail(); own.setOrderId(10L); own.setDishId(5L); own.setName("valid"); own.setNumber(1); own.setAmount(new BigDecimal("25"));
        com.junzhou.entity.OrderDetail foreign=new com.junzhou.entity.OrderDetail(); foreign.setOrderId(20L); foreign.setDishId(5L); foreign.setName("foreign"); foreign.setNumber(1); foreign.setAmount(new BigDecimal("25"));
        assertEquals(0,details.insertBatch(java.util.Arrays.asList(own,foreign)));
        assertEquals(2,jdbc.queryForObject("select count(*) from order_detail",Integer.class));
        jdbc.execute("update dish set tenant_id=2 where id=5");
        assertEquals(0,details.insertBatch(java.util.Collections.singletonList(own)));
        com.junzhou.entity.RefundRequest foreignRefund=new com.junzhou.entity.RefundRequest();
        foreignRefund.setOutRefundNo("refund-20"); foreignRefund.setOrderId(20L); foreignRefund.setOutTradeNo("store-a2"); foreignRefund.setAmountFen(2500L); foreignRefund.setStatus("SUCCESS"); foreignRefund.setAttempts(0); foreignRefund.setQueryOnly(false);
        foreignRefund.setNextAttemptAt(java.time.LocalDateTime.now()); foreignRefund.setCreatedAt(java.time.LocalDateTime.now()); foreignRefund.setUpdatedAt(java.time.LocalDateTime.now());
        assertEquals(0,refunds.update(foreignRefund));
        assertEquals("REQUESTED",jdbc.queryForObject("select status from refund_request where order_id=20",String.class));
        foreignRefund.setOutRefundNo("forged"); assertEquals(0,refunds.insert(foreignRefund));
        foreignRefund.setOrderId(10L); foreignRefund.setOutTradeNo("order-10"); foreignRefund.setTransactionId("forged-transaction");
        assertEquals(0,refunds.insert(foreignRefund));
        assertNull(refunds.getByNumber("refund-20")); assertTrue(refunds.due(java.time.LocalDateTime.now().plusMinutes(1)).isEmpty());
        RequestScope.set(new RequestScope(1L,null,1L,1L,java.util.Collections.singleton(1L)));
        assertNotNull(orders.getById(40L)); assertNull(orders.getById(20L));
        RequestScope.set(new RequestScope(1L,null,1L,2L,java.util.Collections.singleton(1L)));
        assertThrows(RuntimeException.class,()->orders.getById(20L));
        RequestScope.clear(); assertThrows(RuntimeException.class,()->orders.getById(10L));
        assertThrows(SecurityException.class,()->context.getBean(com.junzhou.payment.LegacySystemScope.class).enter());
        assertNull(RequestScope.current());
    }

    @Test void verifiedCallbackWorksAfterAnotherTenantIsAdded() throws Exception {
        jdbc.execute("insert into tenant(id,status) values(2,1)");
        jdbc.execute("insert into store(id,tenant_id,status) values(2,2,1)");
        mvc.perform(signedNotification("/notify/paySuccess",paymentResource("order-10","wx-10"),"TRANSACTION.SUCCESS"))
                .andExpect(status().isOk());
        assertEquals(1,paymentState(10));
        assertNull(RequestScope.current());
    }

    @Test void accountSwitchAffectsNewOrdersButPreservesOriginalOrder() throws Exception {
        WeChatProperties next=new WeChatProperties(); next.setMchid("merchant-next"); next.setAppid("test-app");
        context.getBean(WeChatProperties.class).getAccounts().put("next",next);
        jdbc.execute("insert into payment_account values('next',1,1,'merchant-next','test-app')");
        jdbc.execute("update store_payment_account set payment_account_id='next'");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"addressBookId\":101,\"payMethod\":1,\"amount\":33}"))
                .andExpect(jsonPath("$.code").value(1));
        assertEquals("next",jdbc.queryForObject("select payment_account_id from orders where id<>10",String.class));
        mvc.perform(put("/user/order/payment").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"orderNumber\":\"order-10\"}" )).andExpect(jsonPath("$.code").value(1));
        mvc.perform(signedNotification("/notify/paySuccess",paymentResource("order-10","wx-10"),"TRANSACTION.SUCCESS"))
                .andExpect(status().isOk());
        assertEquals("legacy",jdbc.queryForObject("select payment_account_id from orders where id=10",String.class));
        mvc.perform(put("/user/order/cancel/10").header("authentication",token())).andExpect(jsonPath("$.code").value(1));
        systemBean(PaymentRecoveryService.class).retry(10L);
        assertEquals(1,provider().refundCalls);
        assertEquals("PROCESSING",refundState(10));
    }

    @Test void signedOtherTenantNotificationUsesItsOwnAccountAndCannotPayLegacyOrder() throws Exception {
        WeChatProperties other=new WeChatProperties(); other.setMchid("merchant-other"); other.setAppid("test-app");
        SignedWechatNotifications signer=new SignedWechatNotifications(other,notificationKeys);
        context.getBean(WeChatProperties.class).getAccounts().put("other",other);
        jdbc.execute("insert into tenant(id,status) values(2,1)"); jdbc.execute("insert into store(id,tenant_id,status) values(2,2,1)");
        jdbc.execute("insert into payment_account values('other',2,2,'merchant-other','test-app')");
        JSONObject resource=paymentResource("order-10","wx-10"); resource.put("mchid","merchant-other");
        SignedWechatNotifications.Signed signed=signer.wrap(resource,"TRANSACTION.SUCCESS");
        MockHttpServletRequestBuilder request=post("/notify/paySuccess").contentType(MediaType.APPLICATION_JSON)
                .content(signed.body).header("Wechatpay-Timestamp",signed.timestamp).header("Wechatpay-Nonce",signed.nonce)
                .header("Wechatpay-Serial",signed.serial).header("Wechatpay-Signature",signed.signature);
        mvc.perform(request).andExpect(status().isUnauthorized()); assertEquals(0,paymentState(10));
        jdbc.execute("update orders set tenant_id=2,store_id=2,payment_account_id='other' where id=10");
        mvc.perform(request).andExpect(status().isOk()); assertEquals(1,paymentState(10));
        assertNull(RequestScope.current()); assertNull(BaseContext.getCurrentId());
    }

    @Test void sharedMerchantKeysStillRouteRefundToTheBoundStoreAccount() throws Exception {
        signer(); // Configure legacy verification keys.
        WeChatProperties original=context.getBean(WeChatProperties.class);
        WeChatProperties shared=new WeChatProperties();
        org.springframework.beans.BeanUtils.copyProperties(original,shared,"accounts");
        original.getAccounts().put("store-two",shared);
        jdbc.execute("insert into tenant(id,status) values(2,1)"); jdbc.execute("insert into store(id,tenant_id,status) values(2,2,1)");
        jdbc.execute("insert into payment_account values('store-two',2,2,'test-merchant','test-app')");
        jdbc.execute("update orders set tenant_id=2,store_id=2,payment_account_id='store-two' where id=10");
        mvc.perform(signedNotification("/notify/refundSuccess",refundResource("SUCCESS"),"REFUND.SUCCESS"))
                .andExpect(status().isOk());
        assertEquals(2,paymentState(10)); assertEquals(6,statusOf(10));
        assertEquals(1,jdbc.queryForObject("select count(*) from refund_request where order_id=10",Integer.class));
        assertNull(RequestScope.current());
    }

    @Test void changedMerchantOrMissingOriginalAccountFailsClosed() throws Exception {
        context.getBean(WeChatProperties.class).setMchid("changed-merchant");
        RequestScope.set(new RequestScope(null,42L,1L,1L,Collections.emptySet()));
        OrdersPaymentDTO payment=new OrdersPaymentDTO(); payment.setOrderNumber("order-10");
        assertThrows(IllegalStateException.class,()->context.getBean(OrderService.class).payment(payment));
        RequestScope.clear();
        assertEquals(0,paymentState(10));
        context.getBean(WeChatProperties.class).setMchid("test-merchant");
        jdbc.execute("update orders set payment_account_id=null where id=10");
        mvc.perform(signedNotification("/notify/paySuccess",paymentResource("order-10","wx-10"),"TRANSACTION.SUCCESS"))
                .andExpect(status().isUnauthorized()); assertEquals(0,paymentState(10));
    }

    @AfterEach
    void tearDown() {
        if (mapServer != null) {
            mapServer.verify();
        }
        BaseContext.removeCurrentId(); RequestScope.clear();
        if (jdbc != null) {
            jdbc.execute("SET DB_CLOSE_DELAY 0");
        }
        if (context != null) {
            context.close();
        }
    }

    @Test
    void applicationScanningRegistersOrderDetailMapper() {
        DefaultListableBeanFactory registry = new DefaultListableBeanFactory();
        ClassPathMapperScanner scanner = new ClassPathMapperScanner(registry);
        scanner.setAnnotationClass(Mapper.class);
        scanner.registerFilters();
        scanner.scan("com.junzhou.mapper");
        assertTrue(registry.containsBeanDefinition("orderDetailMapper"),
                "OrderService must be able to inject OrderDetailMapper during application startup");
    }

    @Test
    void unsignedEncryptedNotificationsCannotChangeOrders() throws Exception {
        SignedWechatNotifications.Signed signed=signer().wrap(paymentResource("order-10","wx-10"),"TRANSACTION.SUCCESS");
        mvc.perform(post("/notify/paySuccess").contentType(MediaType.APPLICATION_JSON).content(signed.body))
                .andExpect(status().isUnauthorized());
        assertEquals(0,jdbc.queryForObject("select pay_status from orders where id=10",Integer.class));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"appid","mchid","openid","amount","currency","state","transaction"})
    void signedButMismatchedTransactionsAreRejectedWithoutWrites(String field) throws Exception {
        JSONObject resource=paymentResource("order-10","wx-10");
        if("appid".equals(field)) resource.put("appid","other-app");
        if("mchid".equals(field)) resource.put("mchid","other-merchant");
        if("openid".equals(field)) resource.getJSONObject("payer").put("openid","other-user");
        if("amount".equals(field)) resource.getJSONObject("amount").put("total",2499);
        if("currency".equals(field)) resource.getJSONObject("amount").put("currency","USD");
        if("state".equals(field)) resource.put("trade_state","NOTPAY");
        if("transaction".equals(field)) resource.put("transaction_id","");
        mvc.perform(signedNotification("/notify/paySuccess",resource,"TRANSACTION.SUCCESS"))
                .andExpect(status().is4xxClientError());
        assertEquals(0,jdbc.queryForObject("select pay_status from orders where id=10",Integer.class));
        assertNull(jdbc.queryForObject("select wechat_transaction_id from orders where id=10",String.class));
    }

    @Test
    void paidCancellationPersistsProcessingRatherThanClaimingACompletedRefund() throws Exception {
        jdbc.update("update orders set status=2,pay_status=1 where id=10");
        mvc.perform(put("/user/order/cancel/10").header("authentication",token())).andExpect(jsonPath("$.code").value(1));
        assertEquals(6,statusOf(10));
        assertEquals(3,jdbc.queryForObject("select pay_status from orders where id=10",Integer.class));
        assertEquals(1,jdbc.queryForObject("select count(*) from refund_request where order_id=10",Integer.class));
    }

    @Test
    void aRefundTransportTimeoutStillCommitsTheCancellationAndRecoveryIntent() throws Exception {
        jdbc.update("update orders set status=2,pay_status=1 where id=10");
        context.getBean(TestWeChatPayUtil.class).refundTimesOut=true;
        mvc.perform(put("/user/order/cancel/10").header("authentication",token())).andExpect(jsonPath("$.code").value(1));
        assertEquals(6,statusOf(10));
        assertEquals(3,jdbc.queryForObject("select pay_status from orders where id=10",Integer.class));
        assertEquals("order-10",jdbc.queryForObject("select out_refund_no from refund_request where order_id=10",String.class));
    }

    @Test
    void pickupNumberStartsAtOneAndVerificationIsSingleUse() throws Exception {
        String body="{\"fulfillmentType\":\"PICKUP\",\"contactName\":\"张三\",\"contactPhone\":\"13800000000\",\"payMethod\":1,\"amount\":27}";
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(jsonPath("$.code").value(1));
        Long id=jdbc.queryForObject("select id from orders where id<>10",Long.class);
        jdbc.update("update orders set status=3,pay_status=1,fulfillment_status='PREPARING' where id=?",id);
        String user=mvc.perform(get("/user/order/orderDetail/"+id).header("authentication",token())).andReturn().getResponse().getContentAsString();
        String credential=JSON.parseObject(user).getJSONObject("data").getString("pickupNumber");
        assertNotNull(credential);
        assertEquals("1",credential);
        mvc.perform(get("/admin/order/details/"+id).header("token",adminToken()))
            .andExpect(jsonPath("$.data.pickupToken").doesNotExist()).andExpect(jsonPath("$.data.pickupCredential").doesNotExist());
        adminPut("/admin/order/pickup/verify/"+id,"{\"pickupNumber\":\""+credential+"\"}",0);
        adminPut("/admin/order/pickup/ready/"+id,"{}",1);
        adminPut("/admin/order/pickup/verify/"+id,"{\"pickupNumber\":\"wrong\"}",0);
        adminPut("/admin/order/pickup/verify/"+id,"{\"pickupNumber\":\""+credential+"\"}",1);
        java.sql.Timestamp verified=jdbc.queryForObject("select pickup_verified_at from orders where id=?",java.sql.Timestamp.class,id);
        adminPut("/admin/order/pickup/verify/"+id,"{\"pickupNumber\":\""+credential+"\"}",0);
        assertEquals(verified,jdbc.queryForObject("select pickup_verified_at from orders where id=?",java.sql.Timestamp.class,id));
        assertEquals(5,statusOf(id));
    }

    @ParameterizedTest
    @ValueSource(strings={"status=1,pay_status=0", "status=6,pay_status=1", "pay_status=2", "pay_status=3", "pay_status=4", "refund_status='REQUESTED'", "fulfillment_type='DELIVERY'", "store_id=2", "tenant_id=2"})
    void invalidPickupCannotBeVerified(String change) throws Exception {
        jdbc.update("update orders set fulfillment_type='PICKUP',fulfillment_status='READY',status=3,pay_status=1,pickup_number='1' where id=10");
        jdbc.update("update orders set "+change+" where id=10");
        adminPut("/admin/order/pickup/verify/10","{\"pickupNumber\":\"1\"}",0);
        assertNull(jdbc.queryForObject("select pickup_verified_at from orders where id=10",java.sql.Timestamp.class));
    }

    @Test
    void concurrentPickupVerificationChangesExactlyOneRow() throws Exception {
        jdbc.update("update orders set fulfillment_type='PICKUP',fulfillment_status='READY',status=3,pay_status=1,pickup_number='1' where id=10");
        ExecutorService pool=Executors.newFixedThreadPool(6);
        CountDownLatch start=new CountDownLatch(1);
        java.util.List<Future<Boolean>> results=new java.util.ArrayList<>();
        try {
            for(int i=0;i<6;i++) results.add(pool.submit(()->{
                RequestScope.set(new RequestScope(1L,null,1L,1L,Collections.singleton(1L)));
                try { start.await(); context.getBean(com.junzhou.service.PickupService.class).verify(10L,"1");return true; }
                catch(com.junzhou.exception.OrderBusinessException ex){return false;}
                finally{RequestScope.clear();}
            }));
            start.countDown();int successes=0;
            for(Future<Boolean> result:results) if(result.get(15,TimeUnit.SECONDS))successes++;
            assertEquals(1,successes);assertEquals(5,statusOf(10));
            assertEquals(1L,jdbc.queryForObject("select pickup_verified_by from orders where id=10",Long.class));
        } finally { pool.shutdownNow(); }
    }

    @Test
    void pickupFiltersAndCredentialVisibilityRespectOwnership() throws Exception {
        jdbc.update("update orders set fulfillment_type='PICKUP',fulfillment_status='READY',status=3,pay_status=1,pickup_number='1' where id=10");
        mvc.perform(get("/admin/order/conditionSearch").header("token",adminToken()).param("page","1").param("pageSize","10").param("fulfillmentType","PICKUP").param("fulfillmentStatus","PREPARING"))
            .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/admin/order/conditionSearch").header("token",adminToken()).param("page","1").param("pageSize","10").param("fulfillmentType","PICKUP").param("fulfillmentStatus","READY"))
            .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.records[0].pickupCredential").doesNotExist()).andExpect(jsonPath("$.data.records[0].pickupToken").doesNotExist());
        jdbc.update("update orders set user_id=84 where id=10");
        mvc.perform(get("/user/order/orderDetail/10").header("authentication",token())).andExpect(jsonPath("$.code").value(0));
    }

    private Long allocatePickupNumber(java.time.LocalDate date) {
        return new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).execute(status -> {
            OrderMapper mapper = context.getBean(OrderMapper.class);
            assertTrue(mapper.reservePickupNumber(date) > 0);
            return mapper.currentPickupNumber(date);
        });
    }

    @Test void dailyPickupNumbersAreScopedAndRollbackWithTheOrder() {
        java.time.LocalDate day = java.time.LocalDate.of(2026,11,16);
        RequestScope.set(new RequestScope(null,42L,1L,1L,Collections.emptySet()));
        assertEquals(1L,allocatePickupNumber(day));
        assertEquals(2L,allocatePickupNumber(day));
        assertEquals(1L,allocatePickupNumber(day.plusDays(1)));
        new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).execute(status -> {
            assertEquals(3L,allocatePickupNumber(day));
            status.setRollbackOnly();
            return null;
        });
        assertEquals(3L,allocatePickupNumber(day));
        jdbc.update("insert into store(id,tenant_id,status) values(2,1,1)");
        RequestScope.set(new RequestScope(null,42L,1L,2L,Collections.emptySet()));
        assertEquals(1L,allocatePickupNumber(day));
        jdbc.update("insert into tenant(id,status) values(2,1)");
        jdbc.update("insert into store(id,tenant_id,status) values(3,2,1)");
        RequestScope.set(new RequestScope(null,42L,2L,3L,Collections.emptySet()));
        assertEquals(1L,allocatePickupNumber(day));
        RequestScope.set(new RequestScope(null,42L,1L,3L,Collections.emptySet()));
        assertEquals(0,context.getBean(OrderMapper.class).reservePickupNumber(day));
    }

    @Test void concurrentPickupNumbersAreUnique() throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(6);
        CountDownLatch start=new CountDownLatch(1);
        java.util.List<Future<Long>> results=new java.util.ArrayList<>();
        try {
            for(int i=0;i<6;i++) results.add(pool.submit(() -> {
                RequestScope.set(new RequestScope(null,42L,1L,1L,Collections.emptySet()));
                try { start.await(); return allocatePickupNumber(java.time.LocalDate.of(2026,11,16)); }
                finally { RequestScope.clear(); }
            }));
            start.countDown();
            java.util.Set<Long> numbers=new java.util.TreeSet<>();
            for(Future<Long> result:results) numbers.add(result.get(15,TimeUnit.SECONDS));
            assertEquals(new java.util.TreeSet<>(java.util.Arrays.asList(1L,2L,3L,4L,5L,6L)),numbers);
        } finally { pool.shutdownNow(); }
    }

    @Test
    void pickupQuoteAndSubmitSkipDeliveryAddressAndRange() throws Exception {
        deliveryDistance = 999999;
        mvc.perform(get("/user/order/quote").header("authentication",token()).param("fulfillmentType","PICKUP"))
            .andExpect(jsonPath("$.data.deliveryFee").value(0)).andExpect(jsonPath("$.data.amount").value(27));
        String body="{\"fulfillmentType\":\"PICKUP\",\"contactName\":\"张三\",\"contactPhone\":\"13800000000\",\"payMethod\":1,\"amount\":27,\"clientRequestId\":\"pickup-42\"}";
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(jsonPath("$.code").value(1));
        assertEquals("PICKUP",jdbc.queryForObject("select fulfillment_type from orders where id<>10",String.class));
        assertEquals("1",jdbc.queryForObject("select pickup_number from orders where id<>10",String.class));
        assertEquals(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")),jdbc.queryForObject("select pickup_date from orders where id<>10",java.sql.Date.class).toLocalDate());
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(jsonPath("$.code").value(1));
        assertEquals(1L,jdbc.queryForObject("select last_number from store_pickup_sequence",Long.class));
    }

    @Test
    void pickupVerificationUsesSelectedOrderAcrossDays() throws Exception {
        jdbc.update("update orders set fulfillment_type='PICKUP',fulfillment_status='READY',status=3,pay_status=1,pickup_number='1',order_time='2026-11-15 23:59:00' where id=10");
        adminPut("/admin/order/pickup/verify/10","{\"pickupNumber\":\"2\"}",0);
        adminPut("/admin/order/pickup/verify/10","{\"pickupNumber\":\"1\"}",1);
        assertEquals(5,statusOf(10));
    }

    @Test
    void invalidFulfillmentAndMissingPickupContactAreRejected() throws Exception {
        mvc.perform(get("/user/order/quote").header("authentication",token()).param("fulfillmentType","UNKNOWN"))
            .andExpect(jsonPath("$.code").value(0));
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"fulfillmentType\":\"PICKUP\",\"addressBookId\":101,\"payMethod\":1,\"amount\":33}"))
            .andExpect(jsonPath("$.code").value(0));
    }

    @ParameterizedTest @ValueSource(strings={"DELIVERY","PICKUP","DINE_IN"})
    void threeTypesKeepVerifiedPaymentCancellationAndRefundLifecycle(String type) throws Exception {
        jdbc.update("update orders set fulfillment_type=? where id=10",type);
        mvc.perform(signedNotification("/notify/paySuccess",paymentResource("order-10","wx-10"),"TRANSACTION.SUCCESS"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"));
        assertEquals(1,paymentState(10));assertEquals(2,statusOf(10));
        adminPut("/admin/order/cancel","{\"id\":10,\"cancelReason\":\"异常退款\"}",1);
        mvc.perform(signedNotification("/notify/refundSuccess",refundResource("SUCCESS"),"REFUND.SUCCESS")).andExpect(status().isOk());
        assertEquals(2,paymentState(10));assertEquals(6,statusOf(10));
        assertEquals("CANCELLED",jdbc.queryForObject("select fulfillment_status from orders where id=10",String.class));
    }
    @Test void diningCloseAndSubmissionCannotBothSucceed() throws Exception {
        String session=joinDining();ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);
        try {
            Future<Boolean> submit=pool.submit(()->{
                RequestScope.set(new RequestScope(null,42L,1L,1L,Collections.emptySet()));
                try{start.await();context.getBean(OrderService.class).orderSubmit(JSON.parseObject(diningBody(session,"race"),OrdersSubmitDTO.class));return true;}
                catch(com.junzhou.exception.OrderBusinessException ex){return false;}finally{RequestScope.clear();}
            });
            Future<Boolean> close=pool.submit(()->{
                RequestScope.set(new RequestScope(1L,null,1L,1L,Collections.singleton(1L)));
                try{start.await();context.getBean(com.junzhou.service.DiningService.class).close(7L);return true;}
                catch(com.junzhou.exception.OrderBusinessException ex){return false;}finally{RequestScope.clear();}
            });
            start.countDown();assertNotEquals(submit.get(15,TimeUnit.SECONDS),close.get(15,TimeUnit.SECONDS));
        }finally{pool.shutdownNow();}
    }

    private String joinDining() throws Exception {
        jdbc.update("insert into store_dining_table(id,tenant_id,store_id,name,enabled,qr_token) values(7,1,1,'A7',1,'0123456789abcdef0123456789abcdef')");
        String json=mvc.perform(post("/user/dining/join").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"token\":\"0123456789abcdef0123456789abcdef\"}")).andExpect(jsonPath("$.code").value(1)).andReturn().getResponse().getContentAsString();
        return JSON.parseObject(json).getJSONObject("data").getString("currentSessionId");
    }
    private String diningBody(String session,String request) {
        return "{\"fulfillmentType\":\"DINE_IN\",\"tableId\":7,\"diningSessionId\":\""+session+"\",\"diningToken\":\"0123456789abcdef0123456789abcdef\",\"payMethod\":1,\"amount\":25,\"clientRequestId\":\""+request+"\"}";
    }
    @Test void diningSessionCompletesAndNextGuestsCannotUseOldSession() throws Exception {
        String session=joinDining();
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(diningBody(session,"dining-first"))).andExpect(jsonPath("$.code").value(1));
        Long id=jdbc.queryForObject("select id from orders where id<>10",Long.class);
        assertEquals(session,jdbc.queryForObject("select dining_session_id from orders where id=?",String.class,id));
        adminPut("/admin/dining/7/close","{}",0);
        adminPut("/admin/order/dine/complete/"+id,"{}",0);
        jdbc.update("update orders set status=2,pay_status=1,fulfillment_status='AWAITING_ACCEPTANCE' where id=?",id);
        adminPut("/admin/order/confirm","{\"id\":"+id+"}",1);
        adminPut("/admin/order/delivery/"+id,"{}",0);
        adminPut("/admin/order/dine/complete/"+id,"{}",1);
        adminPut("/admin/order/dine/complete/"+id,"{}",0);
        adminPut("/admin/dining/7/close","{}",1);
        mvc.perform(post("/user/dining/join").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"0123456789abcdef0123456789abcdef\"}")).andExpect(jsonPath("$.code").value(1));
        String next=jdbc.queryForObject("select current_session_id from store_dining_table where id=7",String.class);
        assertNotEquals(session,next);
        jdbc.update("insert into shopping_cart(user_id,dish_id,number,amount) values(42,5,2,12.50)");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(diningBody(session,"old-session"))).andExpect(jsonPath("$.code").value(0));
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(diningBody(next,"new-session"))).andExpect(jsonPath("$.code").value(1));
    }
    @ParameterizedTest @ValueSource(strings={"enabled=0","qr_token='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'","current_session_id=null","store_id=2","tenant_id=2"})
    void diningRejectsRevokedAndCrossScopeTables(String change) throws Exception {
        String session=joinDining();jdbc.update("update store_dining_table set "+change+" where id=7");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(diningBody(session,"bad-scope"))).andExpect(jsonPath("$.code").value(0));
        assertEquals(1,jdbc.queryForObject("select count(*) from orders",Integer.class));
    }
    @Test void diningMembershipIsRequiredAndForgedCodesAreRejected() throws Exception {
        String session=joinDining();jdbc.update("delete from dining_session_member where user_id=42");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(diningBody(session,"outsider"))).andExpect(jsonPath("$.code").value(0));
        mvc.perform(post("/user/dining/resolve").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"}")).andExpect(jsonPath("$.code").value(0));
        mvc.perform(post("/user/dining/resolve").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
    }
    @Test void diningExtraDishesAreSeparateOrdersAndIdempotentRetryKeepsTheFirst() throws Exception {
        String session=joinDining();String first=diningBody(session,"first-dishes");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(first)).andExpect(jsonPath("$.code").value(1));
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(first)).andExpect(jsonPath("$.code").value(1));
        jdbc.update("insert into shopping_cart(user_id,dish_id,number,amount) values(42,5,2,12.50)");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(diningBody(session,"extra-dishes"))).andExpect(jsonPath("$.code").value(1));
        assertEquals(2,jdbc.queryForObject("select count(*) from orders where dining_session_id=?",Integer.class,session));
        assertEquals(2,jdbc.queryForObject("select count(distinct number) from orders where dining_session_id=?",Integer.class,session));
    }

    @Test
    void dineInCannotBypassScanWithOnlyATableId() throws Exception {
        jdbc.update("insert into store_dining_table(id,tenant_id,store_id,name,enabled) values(7,1,1,'A7',1)");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"fulfillmentType\":\"DINE_IN\",\"tableId\":7,\"payMethod\":1,\"amount\":25}"))
            .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void dineInRequiresAnEnabledTableInTheCurrentStoreAndHasNoPackingFee() throws Exception {
        jdbc.update("insert into store_dining_table(id,tenant_id,store_id,name,enabled) values(7,1,1,'A7',1),(8,1,2,'B8',1),(9,1,1,'A9',0),(11,2,1,'C11',1)");
        deliveryDistance=999999;
        mvc.perform(get("/user/order/quote").header("authentication",token()).param("fulfillmentType","DINE_IN"))
            .andExpect(jsonPath("$.data.amount").value(25)).andExpect(jsonPath("$.data.packFee").value(0));
        for (int table : new int[]{8,9,11,999}) {
            mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fulfillmentType\":\"DINE_IN\",\"tableId\":"+table+",\"payMethod\":1,\"amount\":25}"))
                .andExpect(jsonPath("$.code").value(0));
        }
        jdbc.update("update store_dining_table set qr_token='0123456789abcdef0123456789abcdef' where id=7");
        String joined=mvc.perform(post("/user/dining/join").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"0123456789abcdef0123456789abcdef\"}")).andReturn().getResponse().getContentAsString();
        String session=JSON.parseObject(joined).getJSONObject("data").getString("currentSessionId");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"fulfillmentType\":\"DINE_IN\",\"tableId\":7,\"diningSessionId\":\""+session+"\",\"diningToken\":\"0123456789abcdef0123456789abcdef\",\"payMethod\":1,\"amount\":25}"))
            .andExpect(jsonPath("$.code").value(1));
        assertEquals("A7",jdbc.queryForObject("select table_snapshot from orders where id<>10",String.class));
        assertNull(jdbc.queryForObject("select address_book_id from orders where id<>10",Long.class));
    }

    @Test void newOrdersFreezeMerchantIdentityAlongsideStoreSnapshot() throws Exception {
        jdbc.update("update tenant set name='入驻商家甲' where id=1");
        String body="{\"addressBookId\":101,\"payMethod\":1,\"amount\":33,\"clientRequestId\":\"snapshot-merchant\"}";
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(jsonPath("$.code").value(1));
        JSONObject snapshot=JSON.parseObject(jdbc.queryForObject("select store_snapshot from orders where client_request_id='snapshot-merchant'",String.class));
        assertEquals("1",snapshot.getString("merchantId"));
        assertEquals("入驻商家甲",snapshot.getString("merchantName"));
        assertNotNull(snapshot.getString("name"));
        jdbc.update("update tenant set name='改名之后' where id=1");
        assertEquals("入驻商家甲",JSON.parseObject(jdbc.queryForObject("select store_snapshot from orders where client_request_id='snapshot-merchant'",String.class)).getString("merchantName"));
    }

    @Test
    void changedTypeStoreOrCartCannotReuseRequestIdEvenWhenAmountMatches() throws Exception {
        String body="{\"addressBookId\":101,\"payMethod\":1,\"amount\":33,\"clientRequestId\":\"identity-42\"}";
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(jsonPath("$.code").value(1));
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
            .content(body.replace("\"payMethod\"","\"fulfillmentType\":\"PICKUP\",\"payMethod\"")))
            .andExpect(jsonPath("$.code").value(0));
        jdbc.update("insert into shopping_cart (user_id,dish_id,number,amount) values(42,6,2,12.50)");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(jsonPath("$.code").value(0));
        OrdersSubmitDTO dto=JSON.parseObject(body,OrdersSubmitDTO.class);
        RequestScope.set(new RequestScope(null,42L,1L,2L,Collections.emptySet()));
        assertThrows(com.junzhou.exception.OrderBusinessException.class,()->context.getBean(OrderService.class).orderSubmit(dto));
        RequestScope.clear();
        assertEquals(2,jdbc.queryForObject("select count(*) from orders",Integer.class));
    }

    @Test
    void pickupCannotBeDispatchedOrAutomaticallyCompletedAndRefundDoesNotReopenIt() throws Exception {
        jdbc.update("update orders set fulfillment_type='PICKUP',status=3,pay_status=1,fulfillment_status='PREPARING' where id=10");
        adminPut("/admin/order/delivery/10","{}",0);
        assertEquals("PREPARING",jdbc.queryForObject("select fulfillment_status from orders where id=10",String.class));
        adminPut("/admin/order/cancel","{\"id\":10,\"cancelReason\":\"取消\"}",1);
        assertEquals("CANCELLED",jdbc.queryForObject("select fulfillment_status from orders where id=10",String.class));
        RequestScope.set(new RequestScope(null,42L,1L,1L,Collections.emptySet()));
        context.getBean(PaymentLifecycleService.class).confirmPayment(paymentResource("order-10","late-pickup"));
        RequestScope.clear();
        assertEquals("CANCELLED",jdbc.queryForObject("select fulfillment_status from orders where id=10",String.class));
    }

    @Test
    void legacyRequestHashRetriesButRejectsANewDifferentCart() throws Exception {
        String body="{\"addressBookId\":101,\"payMethod\":1,\"amount\":33,\"clientRequestId\":\"legacy-hash-42\"}";
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(jsonPath("$.code").value(1));
        String legacy=com.junzhou.payment.OrderSubmissionIdentity.fingerprint(JSON.parseObject(body,OrdersSubmitDTO.class));
        jdbc.update("update orders set cart_fingerprint=null,submit_fingerprint=? where id<>10",legacy);
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(jsonPath("$.code").value(1));
        jdbc.update("insert into shopping_cart (user_id,dish_id,number,amount) values(42,6,2,12.50)");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void repeatedSubmissionReturnsOriginalOrderAfterTheCartWasConsumed() throws Exception {
        String body="{\"addressBookId\":101,\"payMethod\":1,\"amount\":33,\"tablewareNumber\":2,\"clientRequestId\":\"test-submit-42\"}";
        String first=mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.code").value(1)).andReturn().getResponse().getContentAsString();
        String id=JSON.parseObject(first).getJSONObject("data").getString("id");
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.code").value(1)).andExpect(jsonPath("$.data.id").value(id));
        assertEquals(2,jdbc.queryForObject("select count(*) from orders",Integer.class));
        assertEquals("test-submit-42",jdbc.queryForObject("select client_request_id from orders where id<>10",String.class));
    }

    @Test
    void dispatchRecordsTheActualStartTime() throws Exception {
        jdbc.update("update orders set status=3,pay_status=1 where id=10");
        adminPut("/admin/order/delivery/10","{}",1);
        assertNotNull(jdbc.queryForObject("select dispatch_time from orders where id=10",java.sql.Timestamp.class));
    }

    private SignedWechatNotifications signer() throws Exception {
        if(notificationSigner==null) notificationSigner=new SignedWechatNotifications(context.getBean(WeChatProperties.class),notificationKeys);
        return notificationSigner;
    }

    private JSONObject paymentResource(String number,String transaction) {
        JSONObject resource=JSON.parseObject("{\"appid\":\"test-app\",\"mchid\":\"test-merchant\",\"trade_state\":\"SUCCESS\",\"trade_type\":\"JSAPI\","
                + "\"payer\":{\"openid\":\"openid-42\"},\"amount\":{\"total\":2500,\"currency\":\"CNY\"},\"success_time\":\"2026-10-14T13:00:00+08:00\"}");
        resource.put("out_trade_no",number); resource.put("transaction_id",transaction); return resource;
    }

    private MockHttpServletRequestBuilder signedNotification(String path,JSONObject resource,String event) throws Exception {
        SignedWechatNotifications.Signed signed=signer().wrap(resource,event);
        return post(path).contentType(MediaType.APPLICATION_JSON).content(signed.body)
                .header("Wechatpay-Timestamp",signed.timestamp).header("Wechatpay-Nonce",signed.nonce)
                .header("Wechatpay-Serial",signed.serial).header("Wechatpay-Signature",signed.signature);
    }

    @Test
    void submissionUsesCurrentCatalogSnapshotAndServerFees() throws Exception {
        jdbc.update("update dish set price=17.35,name='新菜名',image='new.png' where id=5");
        submit("42.70", -99).andExpect(jsonPath("$.code").value(1))
                .andExpect(jsonPath("$.data.orderAmount").value(42.70));
        assertEquals(new BigDecimal("42.70"), jdbc.queryForObject("select amount from orders where id<>10", BigDecimal.class));
        assertEquals(2, jdbc.queryForObject("select pack_amount from orders where id<>10", Integer.class));
        assertEquals(new BigDecimal("17.35"), jdbc.queryForObject("select amount from order_detail", BigDecimal.class));
        assertEquals("新菜名", jdbc.queryForObject("select name from order_detail", String.class));
        assertEquals("new.png", jdbc.queryForObject("select image from order_detail", String.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from shopping_cart where user_id=42", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from shopping_cart where user_id=84", Integer.class));
    }

    @ParameterizedTest
    @ValueSource(strings={"0", "-1", "0.001", "25.00", "33.001", "99999999.99"})
    void forgedOrStaleConfirmedAmountCannotCreateAnOrder(String amount) throws Exception {
        submit(amount, 0).andExpect(jsonPath("$.code").value(0));
        assertSubmissionUntouched();
    }

    @Test
    void missingConfirmedAmountIsABusinessRejection() {
        OrdersSubmitDTO input = new OrdersSubmitDTO();
        input.setAddressBookId(101L);
        input.setTablewareNumber(2);
        BaseContext.setCurrentId(42L); RequestScope.set(new RequestScope(null,42L,1L,1L,java.util.Collections.emptySet()));
        assertThrows(com.junzhou.exception.OrderBusinessException.class,
                () -> context.getBean(OrderService.class).orderSubmit(input));
        assertSubmissionUntouched();
    }

    @ParameterizedTest
    @ValueSource(strings={
            "update dish set status=0 where id=5",
            "delete from dish where id=5",
            "update dish set price=null where id=5",
            "update dish set price=-1 where id=5",
            "update dish set price=12.501 where id=5",
            "update dish set price=99999999.99 where id=5",
            "update shopping_cart set number=0 where id=1",
            "update shopping_cart set number=-1 where id=1",
            "update shopping_cart set number=null where id=1",
            "update shopping_cart set setmeal_id=8 where id=1",
            "update shopping_cart set dish_id=null where id=1"})
    void invalidCatalogOrCartCannotBeQuotedOrSubmitted(String mutation) throws Exception {
        jdbc.execute(mutation);
        assertDoesNotThrow(() -> submit("33.00", 2).andExpect(jsonPath("$.code").value(0)));
        mvc.perform(get("/user/order/quote").header("authentication", token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));
        assertSubmissionUntouched();
    }

    @ParameterizedTest
    @ValueSource(strings={
            "update setmeal set status=0 where id=8",
            "delete from setmeal where id=8",
            "update setmeal set price=-1 where id=8",
            "update setmeal set price=null where id=8",
            "update setmeal set price=30.001 where id=8",
            "update dish set status=0 where id=5",
            "delete from dish where id=5",
            "delete from setmeal_dish where setmeal_id=8",
            "update setmeal_dish set copies=0 where setmeal_id=8",
            "update setmeal_dish set copies=null where setmeal_id=8"})
    void invalidSetmealOrComponentCannotBeSold(String mutation) throws Exception {
        jdbc.update("update shopping_cart set dish_id=null,setmeal_id=8 where id=1");
        jdbc.execute(mutation);
        submit("68.00", 2).andExpect(jsonPath("$.code").value(0));
        mvc.perform(get("/user/order/quote").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(0));
        assertSubmissionUntouched();
    }

    @Test
    void settingsSqlPersistsVersionAndRejectsStaleEdits() {
        RequestScope.set(new RequestScope(null,42L,1L,1L,java.util.Collections.emptySet()));
        try {
            com.junzhou.service.StoreSettingsService service = context.getBean(com.junzhou.service.StoreSettingsService.class);
            com.junzhou.entity.StoreSettings settings = service.current();
            settings.setAddress("门店地址"); settings.setLatitude(new BigDecimal("31.123456"));
            settings.setLongitude(new BigDecimal("121.654321")); settings.setDeliveryFee(new BigDecimal("2.50"));
            service.save(settings);
            assertEquals(1L,service.current().getVersion());
            assertEquals(new BigDecimal("2.50"),service.current().getDeliveryFee());
            settings.setVersion(0L);
            assertThrows(com.junzhou.exception.OrderBusinessException.class, () -> service.save(settings));
            assertEquals(1L,service.current().getVersion());
        } finally { RequestScope.clear(); }
    }

    @Test
    void storeFeesAreQuotedAndFrozenOnTheOrder() throws Exception {
        jdbc.update("insert into store_settings(tenant_id,store_id,pack_fee_per_item,delivery_fee,free_delivery_threshold) values(1,1,0.50,9,25)");
        mvc.perform(get("/user/order/quote").header("authentication", token()))
                .andExpect(jsonPath("$.data.packFee").value(1.00))
                .andExpect(jsonPath("$.data.deliveryFee").value(0))
                .andExpect(jsonPath("$.data.amount").value(26.00));
        submit("26.00", 2).andExpect(jsonPath("$.code").value(1));
        String snapshot = jdbc.queryForObject("select pricing_snapshot from orders where id<>10",String.class);
        assertEquals(0, new BigDecimal("1.00").compareTo(JSON.parseObject(snapshot).getBigDecimal("packFee")));
        jdbc.update("update store_settings set pack_fee_per_item=3,delivery_fee=20,version=1");
        assertEquals(snapshot, jdbc.queryForObject("select pricing_snapshot from orders where id<>10",String.class));
        JSONObject storeSnapshot = JSON.parseObject(jdbc.queryForObject("select store_snapshot from orders where id<>10",String.class));
        assertNotNull(storeSnapshot.getBigDecimal("latitude"));
        assertNotNull(storeSnapshot.getBigDecimal("longitude"));
        assertFalse(storeSnapshot.getString("address").isEmpty());
    }

    @Test
    void minimumOrderUsesGoodsAmount() throws Exception {
        jdbc.update("insert into store_settings(tenant_id,store_id,minimum_order_amount) values(1,1,30)");
        submit("33.00",2).andExpect(jsonPath("$.code").value(0));
        assertSubmissionUntouched();
    }

    @Test
    void storeSettingsChangedDuringMapLookupRejectSubmissionWithoutCartLoss() throws Exception {
        deliveryEntered = new CountDownLatch(1); deliveryContinue = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> submitted = pool.submit(() -> {
                RequestScope.set(new RequestScope(null,42L,1L,1L,java.util.Collections.emptySet()));
                try { return context.getBean(OrderService.class).orderSubmit(submission("33.00")); }
                finally { RequestScope.clear(); }
            });
            assertTrue(deliveryEntered.await(10,TimeUnit.SECONDS));
            jdbc.update("insert into store_settings(tenant_id,store_id,version) values(1,1,1)");
            deliveryContinue.countDown();
            ExecutionException failure = assertThrows(ExecutionException.class, () -> submitted.get(10,TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof com.junzhou.exception.OrderBusinessException);
            assertSubmissionUntouched();
        } finally { deliveryContinue.countDown(); pool.shutdownNow(); assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS)); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "update tenant set status=0", "update store set status=0",
            "update store_dish set on_sale=0", "delete from store_dish"
    })
    void unavailableStoreItemBlocksQuoteAndReorder(String update) throws Exception {
        jdbc.update(update);
        jdbc.update("insert into order_detail(name,order_id,dish_id,number,amount) values('snapshot',10,5,1,1)");
        mvc.perform(get("/user/order/quote").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(post("/user/order/repetition/10").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(0));
        assertEquals(2, jdbc.queryForObject("select number from shopping_cart where user_id=42", Integer.class));
    }

    @Test
    void closedStoreRejectsQuote() throws Exception {
        RedisTemplate<String,Object> redis = context.getBean("redisTemplate", RedisTemplate.class);
        org.mockito.Mockito.when(redis.opsForValue().get(org.mockito.ArgumentMatchers.anyString())).thenReturn(0);
        mvc.perform(get("/user/order/quote").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void quoteUsesStorePriceAndRejectsSoldOutSetmealComponent() throws Exception {
        jdbc.update("update store_dish set override_price=0 where dish_id=5");
        mvc.perform(get("/user/order/quote").header("authentication", token()))
                .andExpect(jsonPath("$.data.amount").value(8.00));
        jdbc.update("update shopping_cart set dish_id=null,setmeal_id=8 where user_id=42");
        jdbc.update("update store_setmeal set override_price=10 where setmeal_id=8");
        mvc.perform(get("/user/order/quote").header("authentication", token()))
                .andExpect(jsonPath("$.data.amount").value(28.00));
        jdbc.update("update store_dish set sold_out=1 where dish_id=5");
        mvc.perform(get("/user/order/quote").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void quoteUsesOnlyAuthenticatedCartAndDoesNotWriteAnything() throws Exception {
        jdbc.update("insert into shopping_cart (user_id,name,setmeal_id,number,amount) values (42,'过时套餐',8,1,0.01)");
        mvc.perform(get("/user/order/quote").header("authentication", token()).param("userId", "84"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1))
                .andExpect(jsonPath("$.data.goodsAmount").value(55.00))
                .andExpect(jsonPath("$.data.packAmount").value(3))
                .andExpect(jsonPath("$.data.deliveryFee").value(6))
                .andExpect(jsonPath("$.data.amount").value(64.00))
                .andExpect(jsonPath("$.data.items.length()").value(2));
        assertEquals(1, jdbc.queryForObject("select count(*) from orders", Integer.class));
        assertEquals(3, jdbc.queryForObject("select count(*) from shopping_cart", Integer.class));
        assertEquals(new BigDecimal("0.01"), jdbc.queryForObject("select amount from shopping_cart where user_id=42 and setmeal_id=8", BigDecimal.class));
        mvc.perform(get("/user/order/quote")).andExpect(status().isUnauthorized());
    }

    @Test
    void mixedOrderUsesSetmealPriceAndPackagingPerPurchasedUnit() throws Exception {
        jdbc.update("insert into shopping_cart (user_id,name,setmeal_id,number,amount) values (42,'过时套餐',8,1,0.01)");
        submit("64.00", 999).andExpect(jsonPath("$.code").value(1));
        assertEquals(3, jdbc.queryForObject("select pack_amount from orders where id<>10", Integer.class));
        assertEquals(new BigDecimal("30.00"), jdbc.queryForObject("select amount from order_detail where setmeal_id=8", BigDecimal.class));
        assertEquals(2, jdbc.queryForObject("select count(*) from order_detail", Integer.class));
    }

    @Test
    void pricesUseExactCentsAndExistingOrderSnapshotsStayFrozen() throws Exception {
        jdbc.update("update dish set price=0.10 where id=5");
        jdbc.update("update shopping_cart set number=3 where id=1");
        submit("9.30", 0).andExpect(jsonPath("$.code").value(1));
        jdbc.update("update dish set price=99.99 where id=5");
        assertEquals(new BigDecimal("9.30"), jdbc.queryForObject("select amount from orders where id<>10", BigDecimal.class));
        assertEquals(new BigDecimal("0.10"), jdbc.queryForObject("select amount from order_detail", BigDecimal.class));
        assertEquals(new BigDecimal("25.00"), jdbc.queryForObject("select amount from orders where id=10", BigDecimal.class));
    }

    @Test
    void changesAfterAQuoteRequireConfirmationAgain() throws Exception {
        mvc.perform(get("/user/order/quote").header("authentication", token())).andExpect(jsonPath("$.data.amount").value(33.00));
        jdbc.update("update dish set price=13.00 where id=5");
        submit("33.00", 2).andExpect(jsonPath("$.code").value(0));
        assertSubmissionUntouched();
        mvc.perform(get("/user/order/quote").header("authentication", token())).andExpect(jsonPath("$.data.amount").value(34.00));
        submit("34.00", 2).andExpect(jsonPath("$.code").value(1));
    }

    @Test
    void emptyAuthenticatedCartCannotBeQuotedOrSubmitted() throws Exception {
        jdbc.update("delete from shopping_cart where user_id=42");
        mvc.perform(get("/user/order/quote").header("authentication", token())).andExpect(jsonPath("$.code").value(0));
        submit("33.00", 2).andExpect(jsonPath("$.code").value(0));
        assertEquals(1, jdbc.queryForObject("select count(*) from orders", Integer.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from order_detail", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from shopping_cart", Integer.class));
    }

    private org.springframework.test.web.servlet.ResultActions submit(String amount, int pack) throws Exception {
        return mvc.perform(post("/user/order/submit").header("authentication", token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"addressBookId\":101,\"payMethod\":1,\"tablewareNumber\":2,\"packAmount\":" + pack + ",\"amount\":" + amount + "}"))
                .andExpect(status().isOk());
    }

    private void assertSubmissionUntouched() {
        assertEquals(1, jdbc.queryForObject("select count(*) from orders", Integer.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from order_detail", Integer.class));
        assertEquals(2, jdbc.queryForObject("select count(*) from shopping_cart", Integer.class));
    }

    @Test
    void signedSubmissionPersistsDetailsAndClearsOnlyCurrentUsersCart() throws Exception {
        mvc.perform(post("/user/order/submit").header("authentication", token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"addressBookId\":101,"
                                + "\"payMethod\":1,\"amount\":33.00,\"packAmount\":0,\"tablewareNumber\":2}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1))
                .andExpect(jsonPath("$.data.orderAmount").value(33.00));
        assertEquals(2, jdbc.queryForObject("select count(*) from orders", Integer.class));
        assertEquals("测试路1号", jdbc.queryForObject("select address from orders where id <> 10", String.class));
        assertEquals(42L, jdbc.queryForObject("select user_id from orders where id <> 10", Long.class));
        assertEquals(2, jdbc.queryForObject("select number from order_detail", Integer.class));
        assertEquals(5L, jdbc.queryForObject("select dish_id from order_detail", Long.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from shopping_cart where user_id = 42", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from shopping_cart where user_id = 84", Integer.class));
        assertNull(BaseContext.getCurrentId());
    }

    @Test
    void detailInsertFailureRollsBackOrderAndPreservesCart() {
        jdbc.update("update dish set name = ? where id = 5", String.join("", Collections.nCopies(33, "x")));
        OrdersSubmitDTO submit = new OrdersSubmitDTO();
        submit.setAddressBookId(101L);
        submit.setPayMethod(1);
        submit.setAmount(new BigDecimal("33.00"));
        submit.setPackAmount(0);
        submit.setTablewareNumber(2);
        BaseContext.setCurrentId(42L); RequestScope.set(new RequestScope(null,42L,1L,1L,java.util.Collections.emptySet()));
        assertThrows(RuntimeException.class, () -> context.getBean(OrderService.class).orderSubmit(submit));
        assertEquals(1, jdbc.queryForObject("select count(*) from orders", Integer.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from order_detail", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from shopping_cart where user_id = 42", Integer.class));
    }

    @Test
    void prepaymentReturnsClientParametersWithoutMarkingOrderPaid() throws Exception {
        mvc.perform(put("/user/order/payment").header("authentication", token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"orderNumber\":\"order-10\",\"payMethod\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1))
                .andExpect(jsonPath("$.data.packageStr").value("prepay_id=test-prepay"))
                .andExpect(jsonPath("$.data.nonceStr").value("test-nonce"))
                .andExpect(jsonPath("$.data.timeStamp").value("1700000000"))
                .andExpect(jsonPath("$.data.signType").value("RSA"))
                .andExpect(jsonPath("$.data.paySign").value("test-signature"));
        assertEquals(0, jdbc.queryForObject("select pay_status from orders where id = 10", Integer.class));
        assertNull(BaseContext.getCurrentId());
    }

    @Test
    void alreadyPaidResponseBecomesBusinessError() throws Exception {
        context.getBean(TestWeChatPayUtil.class).alreadyPaid = true;
        mvc.perform(put("/user/order/payment").header("authentication", token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"orderNumber\":\"order-10\",\"payMethod\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.msg").value("该订单已支付"));
    }

    @Test
    void anonymousPaymentIsRejected() throws Exception {
        mvc.perform(put("/user/order/payment").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNumber\":\"order-10\",\"payMethod\":1}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void historyIsPaginatedAndCannotBeScopedToAnotherUser() throws Exception {
        addOrder(11, 42, 5, 1);
        addOrder(12, 84, 5, 1);
        jdbc.update("insert into order_detail (name, order_id, dish_id, number, amount) values ('鱼香肉丝', 11, 5, 2, 12.50)");
        mvc.perform(get("/user/order/historyOrders").header("authentication", token())
                        .param("page", "1").param("pageSize", "1").param("userId", "84"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(11))
                .andExpect(jsonPath("$.data.records[0].orderDetailList[0].number").value(2));
        mvc.perform(get("/user/order/historyOrders").header("authentication", token())
                        .param("page", "1").param("pageSize", "10").param("status", "1"))
                .andExpect(jsonPath("$.data.total").value(1));
    }

    @Test
    void userDetailsRejectForeignAndMissingOrders() throws Exception {
        addOrder(11, 84, 2, 1);
        mvc.perform(get("/user/order/orderDetail/10").header("authentication", token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.number").value("order-10"));
        for (long id : new long[]{11, 999}) {
            mvc.perform(get("/user/order/orderDetail/" + id).header("authentication", token()))
                    .andExpect(jsonPath("$.code").value(0));
        }
    }

    @Test
    void unpaidCancellationKeepsPaymentUnpaidAndRecordsReasonAndTime() throws Exception {
        mvc.perform(put("/user/order/cancel/10").header("authentication", token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1));
        assertEquals(6, statusOf(10));
        assertEquals(0, jdbc.queryForObject("select pay_status from orders where id=10", Integer.class));
        assertNotNull(jdbc.queryForObject("select cancel_time from orders where id=10", java.sql.Timestamp.class));
        assertFalse(jdbc.queryForObject("select cancel_reason from orders where id=10", String.class).isEmpty());
    }

    @Test
    void userCannotCancelAcceptedOrForeignOrders() throws Exception {
        addOrder(11, 42, 3, 1);
        addOrder(12, 84, 1, 0);
        for (long id : new long[]{11, 12, 999}) {
            mvc.perform(put("/user/order/cancel/" + id).header("authentication", token()))
                    .andExpect(jsonPath("$.code").value(0));
        }
        assertEquals(3, statusOf(11));
        assertEquals(1, statusOf(12));
    }

    @Test
    void repetitionAddsDishAndSetmealWithFreshCartIdsAndPreservesExistingCart() throws Exception {
        jdbc.update("insert into order_detail (id, name, order_id, dish_id, dish_flavor, number, amount) "
                + "values (100, '历史菜品', 10, 5, '微辣', 3, 12.50)");
        jdbc.update("insert into order_detail (id, name, order_id, setmeal_id, number, amount) "
                  + "values (101, '历史套餐', 10, 8, 1, 30.00)");
        mvc.perform(post("/user/order/repetition/10").header("authentication", token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1));
        assertEquals(4, jdbc.queryForObject("select count(*) from shopping_cart", Integer.class));
        assertEquals(3, jdbc.queryForObject("select number from shopping_cart where dish_flavor='微辣'", Integer.class));
        assertEquals(42L, jdbc.queryForObject("select user_id from shopping_cart where setmeal_id=8", Long.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from shopping_cart where id in (100,101)", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from orders", Integer.class));
    }

    @Test
    void repetitionRejectsForeignOrdersWithoutChangingCart() throws Exception {
        addOrder(11, 84, 5, 1);
        mvc.perform(post("/user/order/repetition/11").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(0));
        assertEquals(2, jdbc.queryForObject("select count(*) from shopping_cart", Integer.class));
    }

    @Test
    void repetitionMergesTheExistingSkuWithCurrentCatalogDetails() throws Exception {
        jdbc.update("insert into order_detail (name,order_id,dish_id,number,amount) values ('历史名称',10,5,3,0.01)");
        for(int i=0;i<2;i++) {
            mvc.perform(post("/user/order/repetition/10").header("authentication",token())).andExpect(jsonPath("$.code").value(1));
        }
        assertEquals(2,jdbc.queryForObject("select count(*) from shopping_cart",Integer.class));
        assertEquals(8,jdbc.queryForObject("select number from shopping_cart where user_id=42",Integer.class));
        assertEquals("当前菜品",jdbc.queryForObject("select name from shopping_cart where user_id=42",String.class));
        assertEquals(new BigDecimal("12.50"),jdbc.queryForObject("select amount from shopping_cart where user_id=42",BigDecimal.class));
    }

    @Test
    void anUnavailableReorderLineRollsBackEarlierCartChanges() throws Exception {
        jdbc.update("insert into order_detail (id,name,order_id,dish_id,number,amount) values (100,'可售历史菜品',10,5,3,0.01)");
        jdbc.update("insert into order_detail (id,name,order_id,setmeal_id,number,amount) values (101,'已删除套餐',10,999,1,30.00)");
        mvc.perform(post("/user/order/repetition/10").header("authentication",token())).andExpect(jsonPath("$.code").value(0));
        assertEquals(2,jdbc.queryForObject("select number from shopping_cart where user_id=42",Integer.class));
        assertEquals("测试菜品",jdbc.queryForObject("select name from shopping_cart where user_id=42",String.class));
        assertEquals(2,jdbc.queryForObject("select count(*) from shopping_cart",Integer.class));
    }

    private void enforceCartIdentity() {
        jdbc.execute("alter table shopping_cart add product_type int generated always as (case when dish_id is null then 1 else 0 end)");
        jdbc.execute("alter table shopping_cart add product_id bigint generated always as (coalesce(dish_id,setmeal_id))");
        jdbc.execute("alter table shopping_cart add flavor_key varbinary(200) generated always as (stringtoutf8(coalesce(dish_flavor,'')))");
        jdbc.execute("create unique index uk_cart_identity on shopping_cart(tenant_id,store_id,user_id,product_type,product_id,flavor_key)");
    }

    @Test
    void mapValidationAllowsCartWritesAndCheckoutRechecksQuantity() throws Exception {
        enforceCartIdentity();
        deliveryEntered=new CountDownLatch(1); deliveryContinue=new CountDownLatch(1);
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            Future<?> submitted=pool.submit(() -> {
                BaseContext.setCurrentId(42L); RequestScope.set(new RequestScope(null,42L,1L,1L,java.util.Collections.emptySet()));
                try { context.getBean(OrderService.class).orderSubmit(submission("33.00")); }
                finally { BaseContext.removeCurrentId(); RequestScope.clear(); }
            });
            assertTrue(deliveryEntered.await(10,TimeUnit.SECONDS));
            Future<?> added=pool.submit(() -> {
                BaseContext.setCurrentId(42L); RequestScope.set(new RequestScope(null,42L,1L,1L,java.util.Collections.emptySet()));
                try { ShoppingCartDTO input=new ShoppingCartDTO(); input.setDishId(5L); context.getBean(ShoppingCartService.class).add(input); }
                finally { BaseContext.removeCurrentId(); RequestScope.clear(); }
            });
            added.get(10,TimeUnit.SECONDS);
            deliveryContinue.countDown();
            assertThrows(ExecutionException.class, () -> submitted.get(10,TimeUnit.SECONDS));
            assertEquals(1,jdbc.queryForObject("select count(*) from shopping_cart where user_id=42",Integer.class));
            assertEquals(3,jdbc.queryForObject("select number from shopping_cart where user_id=42",Integer.class));
            assertEquals(0,jdbc.queryForObject("select count(*) from order_detail",Integer.class));
            assertEquals(1,jdbc.queryForObject("select count(*) from shopping_cart where user_id=84",Integer.class));
        } finally { deliveryContinue.countDown(); pool.shutdownNow(); assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS)); }
    }

    @Test
    void checkoutReadsTheCartAfterThePrecedingWriterCommits() throws Exception {
        enforceCartIdentity();
        ExecutorService pool=Executors.newSingleThreadExecutor();
        CompletableFuture<Void> submitted=new CompletableFuture<>();
        try {
            new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).execute(status -> {
                jdbc.queryForObject("select id from `user` where id=42 for update",Long.class);
                pool.submit(() -> {
                    BaseContext.setCurrentId(42L); RequestScope.set(new RequestScope(null,42L,1L,1L,java.util.Collections.emptySet()));
                    try { context.getBean(OrderService.class).orderSubmit(submission("46.50")); submitted.complete(null); }
                    catch(Throwable ex) { submitted.completeExceptionally(ex); }
                    finally { BaseContext.removeCurrentId(); RequestScope.clear(); }
                });
                assertBlocked(submitted);
                jdbc.update("update shopping_cart set number=3 where id=1");
                return null;
            });
            submitted.get(10,TimeUnit.SECONDS);
            assertEquals(0,jdbc.queryForObject("select count(*) from shopping_cart where user_id=42",Integer.class));
            assertEquals(3,jdbc.queryForObject("select number from order_detail",Integer.class));
            assertEquals(new BigDecimal("46.50"),jdbc.queryForObject("select amount from orders where id<>10",BigDecimal.class));
        } finally { pool.shutdownNow(); assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS)); }
    }

    private OrdersSubmitDTO submission(String amount) {
        OrdersSubmitDTO input=new OrdersSubmitDTO(); input.setAddressBookId(101L); input.setAmount(new BigDecimal(amount)); input.setPayMethod(1);
        return input;
    }

    private void assertBlocked(Future<?> operation) {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(System.nanoTime()<deadline && !operation.isDone()) {
            if(jdbc.queryForObject("select count(*) from information_schema.sessions where blocker_id is not null",Integer.class)>0) return;
            Thread.yield();
        }
        fail("Cart operation must wait for the preceding user's transaction");
    }

    @Test
    void adminListFetchesDetailsOncePerPageAndPreservesOrder() throws Exception {
        for (int id = 11; id <= 109; id++) addOrder(id, 42, 5, 1);
        jdbc.update("insert into order_detail(id,order_id,name,number,amount) values "
                + "(5,109,'second',1,1),(2,108,'other',3,1),(1,109,'first',2,1)");
        jdbc.execute("SET QUERY_STATISTICS TRUE");
        int expectedQueries = 0;
        for (int size : new int[]{20, 100, 1}) {
            mvc.perform(get("/admin/order/conditionSearch").header("token", adminToken())
                            .param("page", "1").param("pageSize", String.valueOf(size)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(100))
                    .andExpect(jsonPath("$.data.records.length()").value(size))
                    .andExpect(jsonPath("$.data.records[0].orderDishes").value("first*2;second*1"));
            assertEquals(++expectedQueries, detailQueryCount(), "pageSize=" + size);
        }
        mvc.perform(get("/admin/order/conditionSearch").header("token", adminToken())
                        .param("page", "2").param("pageSize", "100"))
                .andExpect(jsonPath("$.data.records.length()").value(0));
        assertEquals(expectedQueries, detailQueryCount());
    }

    private int detailQueryCount() {
        return jdbc.queryForObject("select coalesce(sum(execution_count),0) from information_schema.query_statistics "
                + "where lower(sql_statement) like '%from order_detail%' and lower(sql_statement) not like '%query_statistics%'",
                Integer.class);
    }

    @Test
    void refundFiltersRespectStoreScopePaginationAndLegacyStates() throws Exception {
        addOrder(11, 42, 6, 4);
        addOrder(12, 42, 5, 2);
        addOrder(13, 42, 5, 3);
        addOrder(14, 42, 5, 2);
        addOrder(15, 42, 6, 4);
        addOrder(16, 42, 6, 4);
        jdbc.update("update orders set refund_status='ABNORMAL' where id=11");
        jdbc.update("update orders set refund_status='SUCCESS' where id=12");
        jdbc.update("update orders set refund_status='CLOSED', store_id=2 where id=15");
        jdbc.update("update orders set refund_status='CLOSED' where id=16");
        mvc.perform(get("/admin/order/conditionSearch").header("token",adminToken())
                        .param("page","2").param("pageSize","2").param("refundFilter","ATTENTION"))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records[0].id").value(11));
        mvc.perform(get("/admin/order/conditionSearch").header("token",adminToken())
                        .param("page","1").param("pageSize","10").param("refundFilter","PENDING"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(13));
        mvc.perform(get("/admin/order/conditionSearch").header("token",adminToken())
                        .param("page","1").param("pageSize","10").param("refundFilter","SUCCESS"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(12));
        mvc.perform(get("/admin/order/conditionSearch").header("token",adminToken())
                        .param("page","1").param("pageSize","10").param("refundFilter","UNSUPPORTED"))
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void adminSearchCombinesFiltersAndIncludesDishes() throws Exception {
        addOrder(11, 84, 2, 1);
        jdbc.update("update orders set phone='13800000000', order_time='2026-10-15 12:00:00' where id=11");
        jdbc.update("insert into order_detail (name, order_id, dish_id, number, amount) values ('鱼香肉丝', 11, 5, 2, 12.50)");
        mvc.perform(get("/admin/order/conditionSearch").header("token", adminToken())
                        .param("page", "1").param("pageSize", "10").param("number", "order-11")
                        .param("phone", "138").param("status", "2")
                        .param("beginTime", "2026-10-15 00:00:00").param("endTime", "2026-10-15 23:59:59"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].orderDishes").value("鱼香肉丝*2"));
        mvc.perform(get("/admin/order/details/11").header("token", adminToken()))
                .andExpect(jsonPath("$.data.userId").value(84))
                .andExpect(jsonPath("$.data.orderDetailList[0].dishId").value(5));
    }

    @Test
    void statisticsCountsOnlyTheThreeActiveStates() throws Exception {
        addOrder(11, 42, 2, 1);
        addOrder(12, 84, 2, 1);
        addOrder(13, 42, 3, 1);
        addOrder(14, 42, 4, 1);
        addOrder(15, 42, 6, 0);
        mvc.perform(get("/admin/order/statistics").header("token", adminToken()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.toBeConfirmed").value(2))
                .andExpect(jsonPath("$.data.confirmed").value(1))
                .andExpect(jsonPath("$.data.deliveryInProgress").value(1));
    }

    @Test
    void adminCanConfirmDeliverAndCompleteOnlyInSequence() throws Exception {
        addOrder(11, 42, 2, 1);
        adminPut("/admin/order/confirm", "{\"id\":11,\"status\":6}", 1);
        assertEquals(3, statusOf(11));
        adminPut("/admin/order/complete/11", "", 0);
        adminPut("/admin/order/delivery/11", "", 1);
        assertEquals(4, statusOf(11));
        adminPut("/admin/order/complete/11", "", 1);
        assertEquals(5, statusOf(11));
        assertNotNull(jdbc.queryForObject("select delivery_time from orders where id=11", java.sql.Timestamp.class));
        adminPut("/admin/order/confirm", "{\"id\":11}", 0);
        adminPut("/admin/order/delivery/11", "", 0);
        adminPut("/admin/order/cancel", "{\"id\":11,\"cancelReason\":\"售罄\"}", 0);
    }

    @Test
    void invalidAdminInputsDoNotMutateOrders() throws Exception {
        adminPut("/admin/order/confirm", "{}", 0);
        adminPut("/admin/order/rejection", "{\"id\":10,\"rejectionReason\":\" \"}", 0);
        adminPut("/admin/order/cancel", "{\"id\":10,\"cancelReason\":\"\"}", 0);
        adminPut("/admin/order/delivery/999", "", 0);
        assertEquals(1, statusOf(10));
    }

    @Test
    void paidUserCancellationCreatesOneDurableRefundAndRepeatsSafely() throws Exception {
        addOrder(11, 42, 2, 1);
        mvc.perform(put("/user/order/cancel/11").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(1));
        assertEquals(6, statusOf(11));
        assertEquals(3, jdbc.queryForObject("select pay_status from orders where id=11", Integer.class));
        assertEquals("REQUESTED", refundState(11));
        assertEquals(0, provider().refundCalls);
        mvc.perform(put("/user/order/cancel/11").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(1));
        assertEquals(1, jdbc.queryForObject("select count(*) from refund_request where order_id=11", Integer.class));
    }

    @Test
    void rejectionAndMerchantCancellationPersistTheirOwnReasons() throws Exception {
        addOrder(11, 42, 2, 1);
        addOrder(12, 84, 3, 1);
        adminPut("/admin/order/rejection", "{\"id\":11,\"rejectionReason\":\"菜品售罄\"}", 1);
        adminPut("/admin/order/cancel", "{\"id\":12,\"cancelReason\":\"无法配送\"}", 1);
        assertEquals(6, statusOf(11));
        assertEquals(6, statusOf(12));
        assertEquals("菜品售罄", jdbc.queryForObject("select rejection_reason from orders where id=11", String.class));
        assertEquals("无法配送", jdbc.queryForObject("select cancel_reason from orders where id=12", String.class));
        assertEquals(3, jdbc.queryForObject("select pay_status from orders where id=12", Integer.class));
    }

    @Test
    void refundProviderFailureKeepsCancellationAndDurablePendingRefund() throws Exception {
        addOrder(11, 42, 2, 1);
        context.getBean(TestWeChatPayUtil.class).refundResult = "{\"code\":\"SYSTEM_ERROR\",\"message\":\"退款失败\"}";
        adminPut("/admin/order/rejection", "{\"id\":11,\"rejectionReason\":\"售罄\"}", 1);
        systemBean(PaymentRecoveryService.class).retry(11L);
        assertEquals(6, statusOf(11));
        assertEquals(3, jdbc.queryForObject("select pay_status from orders where id=11", Integer.class));
        assertNotNull(jdbc.queryForObject("select cancel_time from orders where id=11", java.sql.Timestamp.class));
        assertNotNull(jdbc.queryForObject("select last_error from refund_request where order_id=11", String.class));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"timeout", "unknown"})
    void uncertainRefundCannotBeFulfilledAndCanBeRetriedWithSameRefundIdentity(String failure) throws Exception {
        addOrder(11, 42, 2, 1);
        context.getBean(TestWeChatPayUtil.class).refundTimesOut = "timeout".equals(failure);
        if ("unknown".equals(failure)) {
            context.getBean(TestWeChatPayUtil.class).refundResult = "{\"status\":\"UNKNOWN\"}";
        }
        adminPut("/admin/order/rejection", "{\"id\":11,\"rejectionReason\":\"售罄\"}", 1);
        systemBean(PaymentRecoveryService.class).retry(11L);
        assertEquals(6, statusOf(11));
        assertEquals(3, jdbc.queryForObject("select pay_status from orders where id=11", Integer.class));
        java.sql.Timestamp cancelledAt = jdbc.queryForObject("select cancel_time from orders where id=11", java.sql.Timestamp.class);
        adminPut("/admin/order/confirm", "{\"id\":11}", 0);
        context.getBean(TestWeChatPayUtil.class).refundTimesOut = false;
        context.getBean(TestWeChatPayUtil.class).refundResult = "{\"status\":\"SUCCESS\"}";
        systemBean(PaymentRecoveryService.class).retry(11L);
        adminPut("/admin/order/rejection", "{\"id\":11,\"rejectionReason\":\"售罄\"}", 1);
        assertEquals(2, jdbc.queryForObject("select pay_status from orders where id=11", Integer.class));
        assertEquals(cancelledAt, jdbc.queryForObject("select cancel_time from orders where id=11", java.sql.Timestamp.class));
    }

    @Test
    void delayedPaymentCallbackCannotResurrectCancelledOrCompletedOrders() {
        addOrder(11, 42, 6, 2);
        addOrder(12, 42, 5, 1);
        OrderService service = context.getBean(OrderService.class);
        systemBean(PaymentLifecycleService.class).confirmPayment(paymentResource("order-11","wx-11"));
        systemBean(PaymentLifecycleService.class).confirmPayment(paymentResource("order-12","wx-12"));
        assertEquals(6, statusOf(11));
        assertEquals(5, statusOf(12));
    }

    @Test
    void paymentArrivingAfterUnpaidCancellationIsRefundedWithoutReopeningOrder() throws Exception {
        jdbc.update("update orders set status=6, cancel_reason='用户取消', cancel_time='2026-10-14 13:00:00' where id=10");
        mvc.perform(signedNotification("/notify/paySuccess",paymentResource("order-10","wx-10"),"TRANSACTION.SUCCESS"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"));
        assertEquals(6, statusOf(10));
        assertEquals(3, jdbc.queryForObject("select pay_status from orders where id=10", Integer.class));
        assertEquals("用户取消", jdbc.queryForObject("select cancel_reason from orders where id=10", String.class));
        assertEquals(java.sql.Timestamp.valueOf("2026-10-14 13:00:00"),
                jdbc.queryForObject("select cancel_time from orders where id=10", java.sql.Timestamp.class));
        assertNotNull(jdbc.queryForObject("select checkout_time from orders where id=10", java.sql.Timestamp.class));
    }

    @Test
    void latePaymentAcknowledgesDurableIntentAndRecoversWithoutRepeatedPaymentCallback() throws Exception {
        jdbc.update("update orders set status=6 where id=10");
        context.getBean(TestWeChatPayUtil.class).refundResult = "{\"code\":\"SYSTEM_ERROR\"}";
        mvc.perform(signedNotification("/notify/paySuccess",paymentResource("order-10","wx-10"),"TRANSACTION.SUCCESS"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"));
        systemBean(PaymentRecoveryService.class).retry(10L);
        assertEquals(6, statusOf(10));
        assertEquals(3, jdbc.queryForObject("select pay_status from orders where id=10", Integer.class));
        context.getBean(TestWeChatPayUtil.class).refundResult = "{\"status\":\"SUCCESS\"}";
        systemBean(PaymentRecoveryService.class).retry(10L);
        assertEquals(2, jdbc.queryForObject("select pay_status from orders where id=10", Integer.class));
    }

    @Test
    void newRoutesRequireAuthentication() throws Exception {
        mvc.perform(get("/user/order/historyOrders").param("page", "1").param("pageSize", "10"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/order/statistics")).andExpect(status().isUnauthorized());
    }

    @Test
    void submissionRejectsAnotherUsersAddressBeforeWritingAnything() throws Exception {
        jdbc.update("update address_book set user_id=84 where id=101");
        mvc.perform(post("/user/order/submit").header("authentication", token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"addressBookId\":101,\"amount\":25,\"payMethod\":1,\"packAmount\":0,\"tablewareNumber\":2}"))
                .andExpect(jsonPath("$.code").value(0));
        assertEquals(1, jdbc.queryForObject("select count(*) from orders", Integer.class));
        assertEquals(2, jdbc.queryForObject("select count(*) from shopping_cart", Integer.class));
    }

    @Test
    void outsideDeliveryRangeLeavesOrdersAndCartUntouched() throws Exception {
        deliveryDistance = 5001;
        mvc.perform(post("/user/order/submit").header("authentication", token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"addressBookId\":101,\"amount\":33,\"payMethod\":1,\"packAmount\":0,\"tablewareNumber\":2}"))
                .andExpect(jsonPath("$.code").value(0));
        assertEquals(1, jdbc.queryForObject("select count(*) from orders", Integer.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from order_detail", Integer.class));
        assertEquals(2, jdbc.queryForObject("select count(*) from shopping_cart", Integer.class));
    }

    @Test
    void deliveryBoundaryIsAcceptedAndFullAddressIsSaved() throws Exception {
        deliveryDistance = 5000;
        jdbc.update("update address_book set province_name='北京市', city_name='北京市', district_name='海淀区' where id=101");
        mvc.perform(post("/user/order/submit").header("authentication", token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"addressBookId\":101,\"amount\":33,\"payMethod\":1,\"packAmount\":0,\"tablewareNumber\":2}"))
                .andExpect(jsonPath("$.code").value(1));
        assertEquals("北京市北京市海淀区测试路1号", jdbc.queryForObject("select address from orders where id<>10", String.class));
    }

    private void addOrder(long id, long userId, int state, int payment) {
        jdbc.update("insert into orders (id, number, status, user_id, address_book_id, order_time, "
                + "pay_method, pay_status, amount) values (?, ?, ?, ?, 101, '2026-10-15 12:00:00', 1, ?, 25.00)",
                id, "order-" + id, state, userId, payment);
    }

    private int statusOf(long id) {
        return jdbc.queryForObject("select status from orders where id=?", Integer.class, id);
    }

    private void adminPut(String path, String body, int code) throws Exception {
        mvc.perform(put(path).header("token", adminToken()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code));
    }

    private String adminToken() {
        RequestScope previous=RequestScope.current();
        try {
            RequestScope.set(new RequestScope(1L,null,1L,1L,java.util.Collections.singleton(1L)));
            return context.getBean(AdminSessionService.class).issue(context.getBean(EmployeeMapper.class).getById(1L));
        } finally { if(previous==null) RequestScope.clear(); else RequestScope.set(previous); }
    }

    @Test
    void encryptedCallbackUpdatesPaymentAndAcknowledgesWithoutUserToken() throws Exception {
        mvc.perform(signedNotification("/notify/paySuccess",paymentResource("order-10","wx-10"),"TRANSACTION.SUCCESS"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"));
        assertEquals(1, jdbc.queryForObject("select pay_status from orders where id = 10", Integer.class));
        assertEquals(2, jdbc.queryForObject("select status from orders where id = 10", Integer.class));
        assertNotNull(jdbc.queryForObject("select checkout_time from orders where id = 10", java.sql.Timestamp.class));
        assertEquals("保留备注", jdbc.queryForObject("select remark from orders where id = 10", String.class));
        assertEquals(0, new BigDecimal("25.00").compareTo(jdbc.queryForObject(
                "select amount from orders where id = 10", BigDecimal.class)));
    }

    private String token() {
        return JwtUtil.createJWT(JWT_SECRET, 60000,
                new HashMap<>(Collections.singletonMap(JwtClaimsConstant.USER_ID, 42L)));
    }

    private String encryptedNotification() throws Exception {
        String nonce = "0123456789ab";
        String associatedData = "transaction";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(API_KEY.getBytes(StandardCharsets.UTF_8), "AES"),
                new GCMParameterSpec(128, nonce.getBytes(StandardCharsets.UTF_8)));
        cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
        String plainText = "{\"out_trade_no\":\"order-10\",\"transaction_id\":\"wx-10\",\"trade_state\":\"SUCCESS\"}";
        JSONObject resource = new JSONObject();
        resource.put("nonce", nonce);
        resource.put("associated_data", associatedData);
        resource.put("ciphertext", Base64.getEncoder().encodeToString(cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8))));
        JSONObject body = new JSONObject();
        body.put("resource", resource);
        return body.toJSONString();
    }

    private <T> T systemBean(Class<T> type) {
        RequestScope.set(RequestScope.forSystem(1L,1L));
        return context.getBean(type);
    }
    private TestWeChatPayUtil provider() { return context.getBean(TestWeChatPayUtil.class); }
    private String refundState(long id) { return jdbc.queryForObject("select status from refund_request where order_id=?",String.class,id); }
    private int paymentState(long id) { return jdbc.queryForObject("select pay_status from orders where id=?",Integer.class,id); }
    private void cancelPaid() throws Exception {
        jdbc.update("update orders set status=2,pay_status=1,wechat_transaction_id='wx-10' where id=10");
        mvc.perform(put("/user/order/cancel/10").header("authentication",token())).andExpect(jsonPath("$.code").value(1));
    }
    private JSONObject refundResource(String state) {
        // Official refund notification amount has no currency field, unlike query/submit responses.
        return JSON.parseObject("{\"mchid\":\"test-merchant\",\"out_trade_no\":\"order-10\",\"out_refund_no\":\"order-10\","
                +"\"transaction_id\":\"wx-10\",\"refund_id\":\"refund-order-10\",\"refund_status\":\""+state+"\","
                +"\"amount\":{\"total\":2500,\"refund\":2500,\"payer_total\":2500,\"payer_refund\":2500}}");
    }

    @Test void officialRefundSuccessNotificationWithoutCurrencyConfirmsPayment() throws Exception {
        cancelPaid();
        mvc.perform(signedNotification("/notify/refundSuccess",refundResource("SUCCESS"),"REFUND.SUCCESS"))
                .andExpect(status().isOk());
        assertEquals(2,paymentState(10)); assertEquals("SUCCESS",refundState(10));
    }

    @Test void refundNotificationCanPrecedePaymentAndLocalRequest() throws Exception {
        mvc.perform(signedNotification("/notify/refundSuccess",refundResource("SUCCESS"),"REFUND.SUCCESS"))
                .andExpect(status().isOk());
        systemBean(PaymentLifecycleService.class).confirmPayment(paymentResource("order-10","wx-10"));
        assertEquals(6,statusOf(10)); assertEquals(2,paymentState(10));
        assertEquals(1,jdbc.queryForObject("select count(*) from refund_request",Integer.class));
        assertEquals(0,provider().refundCalls);
    }

    @ParameterizedTest @ValueSource(strings={"mchid","order","refund","transaction","total","amount","fraction","currency","event"})
    void signedRefundMismatchesCannotMutateFinancialState(String field) throws Exception {
        cancelPaid(); JSONObject resource=refundResource("SUCCESS");
        if("mchid".equals(field)) resource.put("mchid","wrong-merchant");
        if("order".equals(field)) resource.put("out_trade_no","unknown-order");
        if("refund".equals(field)) resource.put("out_refund_no","other-refund");
        if("transaction".equals(field)) resource.put("transaction_id","wrong-tx");
        if("total".equals(field)) resource.getJSONObject("amount").put("total",2501);
        if("amount".equals(field)) resource.getJSONObject("amount").put("refund",2499);
        if("fraction".equals(field)) resource.getJSONObject("amount").put("refund",new BigDecimal("2500.1"));
        if("currency".equals(field)) resource.getJSONObject("amount").put("currency","USD");
        mvc.perform(signedNotification("/notify/refundSuccess",resource,"event".equals(field)?"REFUND.CLOSED":"REFUND.SUCCESS"))
                .andExpect(status().is4xxClientError());
        assertEquals("REQUESTED",refundState(10)); assertEquals(3,paymentState(10));
    }

    @Test void refundProcessingQueryAndRepeatedNotificationCannotDowngradeSuccess() throws Exception {
        cancelPaid(); provider().refundResult="{\"status\":\"PROCESSING\"}";
        systemBean(PaymentRecoveryService.class).retry(10L);
        assertEquals("PROCESSING",refundState(10)); assertEquals(3,paymentState(10));
        mvc.perform(signedNotification("/notify/refundSuccess",refundResource("SUCCESS"),"REFUND.SUCCESS"))
                .andExpect(status().isOk());
        JSONObject stale=JSON.parseObject(provider().refundResponse("order-10"));
        systemBean(RefundTransactionService.class).recordResult("order-10",stale);
        mvc.perform(signedNotification("/notify/refundSuccess",refundResource("SUCCESS"),"REFUND.SUCCESS"))
                .andExpect(status().isOk());
        assertEquals("SUCCESS",refundState(10)); assertEquals(2,paymentState(10));
    }

    @ParameterizedTest @ValueSource(strings={"CLOSED","ABNORMAL"})
    void failedRefundRemainsVisibleAndDoesNotAutoResubmit(String state) throws Exception {
        cancelPaid();
        mvc.perform(signedNotification("/notify/refundSuccess",refundResource(state),"REFUND."+state))
                .andExpect(status().isOk());
        systemBean(PaymentRecoveryService.class).processDue();
        assertEquals(state,refundState(10)); assertEquals(4,paymentState(10));
        assertEquals(0,provider().refundCalls);
        mvc.perform(get("/user/order/queryOrdersCheckStatus").header("authentication",token())
                .param("page","1").param("pageSize","10").param("payStatus","2"))
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.records[0].refundStatus").value(state));
    }

    @Test void backgroundPaymentCandidatesCarryDatabaseOwnershipAndExistingLeasesExcludeClaims() throws Exception {
        cancelPaid();
        SqlSessionFactory factory=context.getBean(SqlSessionFactory.class);
        if(!factory.getConfiguration().hasMapper(com.junzhou.mapper.OrderMaintenanceMapper.class))
            factory.getConfiguration().addMapper(com.junzhou.mapper.OrderMaintenanceMapper.class);
        com.junzhou.mapper.OrderMaintenanceMapper mapper=new SqlSessionTemplate(factory).getMapper(com.junzhou.mapper.OrderMaintenanceMapper.class);
        RequestScope.clear();
        java.util.List<Orders> candidates=com.junzhou.task.BackgroundJobScope.scan(() -> mapper.refundCandidates(0,LocalDateTime.now()));
        assertEquals(1,candidates.size());
        assertEquals(1L,candidates.get(0).getTenantId()); assertEquals(1L,candidates.get(0).getStoreId());
        assertEquals("order-10",candidates.get(0).getNumber());
        jdbc.update("update refund_request set lease_until='2099-01-01 00:00:00' where order_id=10");
        assertTrue(com.junzhou.task.BackgroundJobScope.scan(() -> mapper.refundCandidates(0,LocalDateTime.now())).isEmpty());
        jdbc.update("update orders set pay_status=0,wechat_trade_state=null,payment_check_time=null where id=10");
        assertEquals(1,com.junzhou.task.BackgroundJobScope.scan(() -> mapper.cancelledCandidates(0,LocalDateTime.now())).size());
        jdbc.update("update orders set tenant_id=2 where id=10");
        assertTrue(com.junzhou.task.BackgroundJobScope.scan(() -> mapper.cancelledCandidates(0,LocalDateTime.now())).isEmpty());
    }

    @Test void uncertainRefundQueriesBeforeResubmittingAndUsesTheSameIdentityOnlyOn404() throws Exception {
        cancelPaid(); provider().refundTimesOut=true;
        systemBean(PaymentRecoveryService.class).retry(10L);
        assertEquals(1,provider().refundCalls); assertEquals(0,provider().refundQueries);
        provider().refundTimesOut=false; provider().refundMissing=true; provider().refundResult="{\"status\":\"SUCCESS\"}";
        systemBean(PaymentRecoveryService.class).retry(10L);
        assertEquals(1,provider().refundQueries); assertEquals(2,provider().refundCalls);
        assertEquals("SUCCESS",refundState(10));
    }

    @Test void legacyUnconfirmedRefundIsQueryOnlyEvenWhenProviderSaysNotFound() throws Exception {
        jdbc.update("update orders set status=6,pay_status=2 where id=10");
        systemBean(PaymentLifecycleService.class).confirmPayment(paymentResource("order-10","wx-10"));
        provider().refundMissing=true;
        systemBean(PaymentRecoveryService.class).retry(10L);
        assertEquals("VERIFYING",refundState(10)); assertEquals(0,provider().refundCalls);
        assertEquals(1,provider().refundQueries); assertEquals(3,paymentState(10));
    }

    @Test void expiredLeaseCanRecoverButStaleWorkerCannotOverwriteAConfirmedResult() throws Exception {
        cancelPaid(); RefundTransactionService transactions=systemBean(RefundTransactionService.class);
        com.junzhou.entity.RefundRequest old=transactions.claim("order-10",true);
        assertNull(transactions.claim("order-10",true));
        jdbc.update("update refund_request set lease_until='2020-01-01 00:00:00' where order_id=10");
        com.junzhou.entity.RefundRequest current=transactions.claim("order-10",true);
        transactions.recordFailure(old,"STALE");
        assertEquals(current.getLeaseToken(),jdbc.queryForObject("select lease_token from refund_request",String.class));
        mvc.perform(signedNotification("/notify/refundSuccess",refundResource("SUCCESS"),"REFUND.SUCCESS")).andExpect(status().isOk());
        systemBean(RefundTransactionService.class).recordFailure(current,"TIMEOUT");
        assertEquals("SUCCESS",refundState(10)); assertEquals(2,paymentState(10));
    }


    private void mockOrder() {
        context.getEnvironment().setActiveProfiles("test");
        org.springframework.test.context.support.TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,"sky.payment.channel=mock");
        jdbc.execute("alter table orders add if not exists payment_channel varchar(16) default 'WECHAT' not null");
        jdbc.update("update orders set payment_channel='MOCK' where id=10");
    }
    private org.springframework.test.web.servlet.ResultActions mockOutcome(String outcome) throws Exception {
        return mvc.perform(post("/user/order/10/payment/mock").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"outcome\":\""+outcome+"\"}"));
    }
    @Test void mockNewOrderPersistsChannelWithoutMerchantCredentials() throws Exception {
        mockOrder(); context.getBean(WeChatProperties.class).setMchid(null);
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"addressBookId\":101,\"payMethod\":1,\"amount\":33,\"clientRequestId\":\"mock-new-order\"}"))
            .andExpect(jsonPath("$.code").value(1));
        assertEquals("MOCK",jdbc.queryForObject("select payment_channel from orders where client_request_id='mock-new-order'",String.class));
    }
    @Test void mockModeCannotPrepayHistoricalWechatOrders() throws Exception {
        mockOrder(); jdbc.update("update orders set payment_channel='WECHAT' where id=10");
        mvc.perform(put("/user/order/payment").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"orderNumber\":\"order-10\",\"payMethod\":1}"))
            .andExpect(jsonPath("$.code").value(0));
        assertEquals(0,paymentState(10));
    }
    @Test void mockChannelStateSurvivesGatewayRecreationAndLatePaymentRefunds() throws Exception {
        mockOrder(); mockOutcome("LOST_NOTIFY").andExpect(jsonPath("$.data.payStatus").value(0));
        MockPaymentGateway rebuilt=new MockPaymentGatewayImpl(
            context.getBean(PaymentChannelSettings.class),context.getBean(OrderMapper.class),context.getBean(UserMapper.class),context.getBean(DataSource.class));
        RequestScope.set(new RequestScope(null,42L,1L,1L,java.util.Collections.emptySet()));
        assertEquals("SUCCESS",rebuilt.query(10L).getString("trade_state"));
        RequestScope.clear();
        mvc.perform(put("/user/order/cancel/10").header("authentication",token())).andExpect(jsonPath("$.code").value(1));
        systemBean(PaymentRecoveryService.class).reconcileOrder(10L);
        assertEquals(6,statusOf(10)); assertEquals(3,paymentState(10));
        processDueMockRefund();
        assertEquals("SUCCESS",refundState(10)); assertEquals(2,paymentState(10));
    }

    @Test void mockPrepayNeedsNoMerchantSecretsAndUsesNoWechatNetwork() throws Exception {
        mockOrder(); context.getBean(WeChatProperties.class).setMchid(null);
        mvc.perform(put("/user/order/payment").header("authentication",token()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"orderNumber\":\"order-10\",\"payMethod\":1}"))
            .andExpect(jsonPath("$.code").value(1)).andExpect(jsonPath("$.data.channel").value("MOCK"));
        assertEquals(0,provider().paymentQueries);
    }
    @Test void mockSuccessIsIdempotentAndUsesNormalPaymentLifecycle() throws Exception {
        mockOrder();
        mockOutcome("SUCCESS").andExpect(jsonPath("$.code").value(1)).andExpect(jsonPath("$.data.payStatus").value(1));
        mockOutcome("SUCCESS").andExpect(jsonPath("$.data.payStatus").value(1));
        assertEquals(2,statusOf(10));
        assertEquals(1,jdbc.queryForObject("select count(*) from mock_payment",Integer.class));
        assertTrue(jdbc.queryForObject("select wechat_transaction_id from orders where id=10",String.class).startsWith("MOCK_"));
    }
    @ParameterizedTest @ValueSource(strings={"FAILED","CANCELLED"})
    void mockFailureAndCashierCancelKeepOrderUnpaidAndCanRetry(String outcome) throws Exception {
        mockOrder(); mockOutcome(outcome).andExpect(jsonPath("$.data.payStatus").value(0));
        assertEquals(1,statusOf(10));
        mockOutcome("SUCCESS").andExpect(jsonPath("$.data.payStatus").value(1));
    }
    @Test void mockLostNotificationIsRecoveredByExistingActiveQuery() throws Exception {
        mockOrder(); mockOutcome("LOST_NOTIFY").andExpect(jsonPath("$.data.payStatus").value(0));
        mvc.perform(post("/user/order/10/payment/confirm").header("authentication",token()))
            .andExpect(jsonPath("$.data.payStatus").value(1));
        assertEquals(0,provider().paymentQueries);
    }
    @Test void mockRefundReusesDurableRefundWorker() throws Exception {
        mockOrder(); mockOutcome("SUCCESS").andExpect(jsonPath("$.data.payStatus").value(1));
        mvc.perform(put("/user/order/cancel/10").header("authentication",token())).andExpect(jsonPath("$.code").value(1));
        processDueMockRefund();
        assertEquals("SUCCESS",refundState(10)); assertEquals(2,paymentState(10)); assertEquals(0,provider().refundCalls);
    }

    private void processDueMockRefund() {
        assertEquals("REQUESTED", refundState(10));
        // Model a worker polling after the queued timestamp, independent of database rounding.
        jdbc.update("update refund_request set next_attempt_at=? where order_id=?",
                LocalDateTime.now().minusSeconds(1), 10L);
        systemBean(PaymentRecoveryService.class).processDue();
    }
    @Test void mockEndpointCannotChangeRealOrdersOrOtherUsers() throws Exception {
        mockOutcome("SUCCESS").andExpect(status().isForbidden());
        mockOrder(); jdbc.update("update orders set user_id=84 where id=10");
        mockOutcome("SUCCESS").andExpect(status().isForbidden()); assertEquals(0,paymentState(10));
    }
    @Test void mockEndpointRejectsProductionAndUnknownOutcomes() throws Exception {
        mockOrder(); mockOutcome("WHATEVER").andExpect(jsonPath("$.code").value(0));
        context.getEnvironment().setActiveProfiles("prod");
        mockOutcome("SUCCESS").andExpect(status().isForbidden()); assertEquals(0,paymentState(10));
    }

    @Test void pendingPaymentWithLostNotificationIsConfirmedBeforeTimeout() {
        provider().queriedPayment=paymentResource("order-10","wx-10");
        systemBean(PaymentRecoveryService.class).reconcileOrder(10L);
        assertEquals(2,statusOf(10)); assertEquals(1,paymentState(10));
        assertEquals(1,provider().paymentQueries); assertEquals(0,provider().closeCalls);
        assertEquals(0,jdbc.queryForObject("select count(*) from refund_request",Integer.class));
        systemBean(PaymentRecoveryService.class).reconcileOrder(10L);
        assertEquals(1,provider().paymentQueries);
    }

    @ParameterizedTest @ValueSource(strings={"NOTPAY","USERPAYING","CLOSED"})
    void pendingPaymentIsNeverClosedOrMarkedPaidByNonSuccess(String state) {
        provider().queriedPayment=JSON.parseObject("{\"out_trade_no\":\"order-10\",\"trade_state\":\""+state+"\"}");
        systemBean(PaymentRecoveryService.class).reconcileOrder(10L);
        assertEquals(1,provider().paymentQueries); assertEquals(0,provider().closeCalls);
        assertEquals(1,statusOf(10)); assertEquals(0,paymentState(10));
    }

    @Test void pendingPaymentQueriesAreThrottledAndRetryAfterFailure() {
        provider().paymentQueryFails=true;
        systemBean(PaymentRecoveryService.class).reconcileOrder(10L);
        systemBean(PaymentRecoveryService.class).reconcileOrder(10L);
        assertEquals(1,provider().paymentQueries); assertEquals(0,paymentState(10));
        jdbc.update("update orders set payment_check_time=? where id=10",LocalDateTime.now().minusSeconds(4));
        provider().paymentQueryFails=false; provider().queriedPayment=paymentResource("order-10","wx-10");
        systemBean(PaymentRecoveryService.class).reconcileOrder(10L);
        assertEquals(2,provider().paymentQueries); assertEquals(1,paymentState(10));
    }

    @Test void pendingQueryCannotConfirmWrongAmountAndCancellationDuringQueryCreatesRefund() {
        provider().queriedPayment=paymentResource("order-10","wx-10");
        provider().queriedPayment.getJSONObject("amount").put("total",1);
        systemBean(PaymentRecoveryService.class).reconcileOrder(10L);
        assertEquals(1,provider().paymentQueries); assertEquals(0,paymentState(10));
        jdbc.update("update orders set payment_check_time=null where id=10");
        provider().queriedPayment=paymentResource("order-10","wx-10");
        provider().duringPaymentQuery=()->jdbc.update("update orders set status=6 where id=10");
        systemBean(PaymentRecoveryService.class).reconcileOrder(10L);
        assertEquals(6,statusOf(10)); assertEquals(3,paymentState(10)); assertEquals("REQUESTED",refundState(10));
    }

    @Test void paymentConfirmationEndpointChecksOwnershipAndReturnsPersistedPayment() throws Exception {
        provider().queriedPayment=paymentResource("order-10","wx-10");
        mvc.perform(post("/user/order/10/payment/confirm").header("authentication",token()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1))
            .andExpect(jsonPath("$.data.payStatus").value(1)).andExpect(jsonPath("$.data.status").value(2));
        mvc.perform(post("/user/order/10/payment/confirm").header("authentication",token()))
            .andExpect(jsonPath("$.data.payStatus").value(1));
        assertEquals(1,provider().paymentQueries);
    }

    @Test void paymentConfirmationRejectsOtherUsersAndStoresBeforeProviderCall() throws Exception {
        addOrder(11,84,1,0);
        jdbc.execute("insert into store(id,tenant_id,status) values(2,1,1)");
        addOrder(12,42,1,0); jdbc.update("update orders set store_id=2 where id=12");
        for(int id:new int[]{11,12,999}) mvc.perform(post("/user/order/"+id+"/payment/confirm").header("authentication",token()))
            .andExpect(jsonPath("$.code").value(0));
        assertEquals(0,provider().paymentQueries);
    }

    @Test void paymentConfirmationReturnsUnconfirmedStateWhenProviderUnavailable() throws Exception {
        provider().paymentQueryFails=true;
        mvc.perform(post("/user/order/10/payment/confirm").header("authentication",token()))
            .andExpect(jsonPath("$.code").value(1)).andExpect(jsonPath("$.data.payStatus").value(0));
        assertEquals(1,provider().paymentQueries);
    }


    @Test void pendingPaymentCandidateScanFiltersStateRecencyOwnershipAndCursor() {
        SqlSessionFactory factory=context.getBean(SqlSessionFactory.class);
        if(!factory.getConfiguration().hasMapper(OrderMaintenanceMapper.class)) factory.getConfiguration().addMapper(OrderMaintenanceMapper.class);
        OrderMaintenanceMapper mapper=new SqlSessionTemplate(factory).getMapper(OrderMaintenanceMapper.class);
        for(long id=11;id<=15;id++) addOrder(id,42,1,0);
        jdbc.execute("insert into tenant(id,status) values(2,1)");
        jdbc.execute("insert into store(id,tenant_id,status) values(3,2,1)");
        jdbc.update("update orders set pay_status=1 where id=11");
        jdbc.update("update orders set payment_check_time=? where id=12",LocalDateTime.now());
        jdbc.update("update orders set status=6 where id=13");
        jdbc.update("update orders set tenant_id=2 where id=14");
        jdbc.update("update orders set tenant_id=2,store_id=3 where id=15");
        RequestScope.clear();
        java.util.List<Orders> candidates=com.junzhou.task.BackgroundJobScope.scan(() -> mapper.pendingPaymentCandidates(0,LocalDateTime.now().minusSeconds(5)));
        assertEquals(2,candidates.size()); assertEquals(10L,candidates.get(0).getId());
        assertEquals(15L,candidates.get(1).getId()); assertEquals(2L,candidates.get(1).getTenantId()); assertEquals(3L,candidates.get(1).getStoreId());
        assertEquals(15L,com.junzhou.task.BackgroundJobScope.scan(() -> mapper.pendingPaymentCandidates(10,LocalDateTime.now().minusSeconds(5))).get(0).getId());
        RequestScope.set(RequestScope.forSystem(1L,1L));
        assertThrows(Exception.class,()->mapper.pendingPaymentCandidates(0,LocalDateTime.now()));
    }

    @Test void concurrentPaymentChecksOnlyClaimOneProviderAttempt() throws Exception {
        OrderMapper mapper=context.getBean(OrderMapper.class);
        ExecutorService workers=Executors.newFixedThreadPool(2);
        CountDownLatch start=new CountDownLatch(1);
        LocalDateTime now=LocalDateTime.now();
        Callable<Integer> claim=()-> {
            RequestScope.set(RequestScope.forSystem(1L,1L));
            try { assertTrue(start.await(5,TimeUnit.SECONDS)); return mapper.claimPaymentCheck(10L,now,now.minusSeconds(3)); }
            finally { RequestScope.clear(); }
        };
        try {
            Future<Integer> a=workers.submit(claim), b=workers.submit(claim); start.countDown();
            assertEquals(1,a.get(10,TimeUnit.SECONDS)+b.get(10,TimeUnit.SECONDS));
        } finally { workers.shutdownNow(); }
    }

    @Test void backgroundRecoveryScansPendingOrdersWithTrustedOwnership() {
        SqlSessionFactory factory=context.getBean(SqlSessionFactory.class);
        if(!factory.getConfiguration().hasMapper(OrderMaintenanceMapper.class)) factory.getConfiguration().addMapper(OrderMaintenanceMapper.class);
        OrderMaintenanceMapper mapper=new SqlSessionTemplate(factory).getMapper(OrderMaintenanceMapper.class);
        com.junzhou.task.PaymentRecoveryTask task=new com.junzhou.task.PaymentRecoveryTask();
        org.springframework.test.util.ReflectionTestUtils.setField(task,"candidates",mapper);
        org.springframework.test.util.ReflectionTestUtils.setField(task,"refunds",context.getBean(PaymentRecoveryService.class));
        org.springframework.test.util.ReflectionTestUtils.setField(task,"enabled",true);
        provider().queriedPayment=paymentResource("order-10","wx-10");
        task.recover();
        assertEquals(1,paymentState(10)); assertEquals(1,provider().paymentQueries); assertNull(RequestScope.current());
    }

    @Test void cancelledPaymentWithLostNotificationIsRecoveredByAuthenticatedQuery() {
        jdbc.update("update orders set status=6 where id=10");
        provider().queriedPayment=paymentResource("order-10","wx-10");
        systemBean(PaymentRecoveryService.class).reconcileCancelled();
        assertEquals(6,statusOf(10)); assertEquals(3,paymentState(10)); assertEquals("REQUESTED",refundState(10));
    }

    @Test void unpaidCancelledProviderOrderIsClosedWithoutRefund() {
        jdbc.update("update orders set status=6 where id=10");
        provider().queriedPayment=JSON.parseObject("{\"out_trade_no\":\"order-10\",\"trade_state\":\"NOTPAY\"}");
        systemBean(PaymentRecoveryService.class).reconcileCancelled();
        assertEquals(1,provider().closeCalls); assertEquals(0,paymentState(10));
        assertEquals("CLOSED",jdbc.queryForObject("select wechat_trade_state from orders",String.class));
    }

    @Test void paymentTransactionCannotBeBoundToTwoOrders() {
        addOrder(11,42,1,0);
        systemBean(PaymentLifecycleService.class).confirmPayment(paymentResource("order-10","wx-10"));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                ()->systemBean(PaymentLifecycleService.class).confirmPayment(paymentResource("order-11","wx-10")));
        assertEquals(0,paymentState(11)); assertEquals(1,statusOf(11));
    }

    @Test void submissionKeyCannotBeReusedWithChangedIntent() throws Exception {
        String body="{\"addressBookId\":101,\"payMethod\":1,\"amount\":33,\"clientRequestId\":\"immutable-submit\"}";
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.code").value(1));
        mvc.perform(post("/user/order/submit").header("authentication",token()).contentType(MediaType.APPLICATION_JSON).content(body.replace("33","34")))
                .andExpect(jsonPath("$.code").value(0));
        assertEquals(2,jdbc.queryForObject("select count(*) from orders",Integer.class));
    }

    @Test void reminderEndpointOnlyDeliversTheCurrentUsersOrder() throws Exception {
        WebSocketServer sockets = org.mockito.Mockito.mock(WebSocketServer.class);
        org.springframework.test.util.ReflectionTestUtils.setField(context.getBean(OrderService.class), "webSocketServer", sockets);
        mvc.perform(get("/user/order/reminder/10").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(1));
        org.mockito.Mockito.verify(sockets).sendToStore(org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.anyString());
        jdbc.update("update orders set user_id=84 where id=10");
        mvc.perform(get("/user/order/reminder/10").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(0));
        jdbc.update("update orders set user_id=42,store_id=2 where id=10");
        mvc.perform(get("/user/order/reminder/10").header("authentication", token()))
                .andExpect(jsonPath("$.code").value(0));
        org.mockito.Mockito.verifyNoMoreInteractions(sockets);
    }

    @Test void paymentBroadcastOccursOnceOnlyAfterTheFinancialTransactionCommits() throws Exception {
        org.springframework.web.socket.WebSocketSession session=org.mockito.Mockito.mock(org.springframework.web.socket.WebSocketSession.class);
        org.mockito.Mockito.when(session.isOpen()).thenReturn(true);
        org.mockito.Mockito.when(session.getId()).thenReturn("payment-test");
        java.util.Map<String,Object> attrs=new java.util.HashMap<>(); attrs.put("orderToken","test"); attrs.put("orderTenant",1L); attrs.put("orderStore",1L);
        org.mockito.Mockito.when(session.getAttributes()).thenReturn(attrs);
        WebSocketServer sockets=context.getBean(WebSocketServer.class);
        com.junzhou.websocket.OrderSocketAuth auth=org.mockito.Mockito.mock(com.junzhou.websocket.OrderSocketAuth.class);
        org.mockito.Mockito.when(auth.authenticate("test",1L)).thenReturn(new RequestScope(42L,null,1L,1L,java.util.Collections.singleton(1L)));
        org.springframework.test.util.ReflectionTestUtils.setField(sockets,"auth",auth);
        sockets.afterConnectionEstablished(session);
        try {
            PaymentLifecycleService payments=systemBean(PaymentLifecycleService.class);
            TransactionTemplate transaction=new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            assertThrows(IllegalStateException.class,()->transaction.execute(ignored->{
                payments.confirmPayment(paymentResource("order-10","wx-10"));
                throw new IllegalStateException("Simulated rollback after payment processing");
            }));
            assertEquals(0,paymentState(10));
            org.mockito.Mockito.verify(session,org.mockito.Mockito.never()).sendMessage(org.mockito.ArgumentMatchers.any());
            payments.confirmPayment(paymentResource("order-10","wx-10"));
            java.sql.Timestamp first=jdbc.queryForObject("select checkout_time from orders where id=10",java.sql.Timestamp.class);
            payments.confirmPayment(paymentResource("order-10","wx-10"));
            org.mockito.Mockito.verify(session,org.mockito.Mockito.times(1)).sendMessage(org.mockito.ArgumentMatchers.any());
            assertEquals(first,jdbc.queryForObject("select checkout_time from orders where id=10",java.sql.Timestamp.class));
        } finally { sockets.afterConnectionClosed(session,org.springframework.web.socket.CloseStatus.NORMAL); }
    }

    @Test void concurrentRetriesWithTheSameSubmissionKeyCreateOnlyOneOrder() throws Exception {
        String body="{\"addressBookId\":101,\"payMethod\":1,\"amount\":33,\"clientRequestId\":\"concurrent-retry\"}";
        deliveryEntered=new CountDownLatch(1); deliveryContinue=new CountDownLatch(1);
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            Callable<String> submit=()->mvc.perform(post("/user/order/submit").header("authentication",token())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(jsonPath("$.code").value(1))
                    .andReturn().getResponse().getContentAsString();
            Future<String> first=pool.submit(submit);
            assertTrue(deliveryEntered.await(10,TimeUnit.SECONDS));
            Future<String> second=pool.submit(submit);
            deliveryContinue.countDown();
            String firstId=JSON.parseObject(first.get(15,TimeUnit.SECONDS)).getJSONObject("data").getString("id");
            String secondId=JSON.parseObject(second.get(15,TimeUnit.SECONDS)).getJSONObject("data").getString("id");
            assertEquals(firstId,secondId);
            assertEquals(1,jdbc.queryForObject("select count(*) from orders where client_request_id='concurrent-retry'",Integer.class));
        } finally {
            deliveryContinue.countDown(); pool.shutdownNow(); assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));
        }
    }

    static class TestWeChatPayUtil extends WeChatPayUtil {
        boolean alreadyPaid;
        boolean refundTimesOut;
        boolean refundMissing;
        int refundCalls;
        int refundQueries;
        int closeCalls;
        int paymentQueries;
        Runnable duringPaymentQuery;
        boolean paymentQueryFails;
        JSONObject queriedPayment;
        String refundResult = "{\"status\":\"PROCESSING\"}";

        private String refundResponse(String number) {
            JSONObject result=JSON.parseObject(refundResult);
            result.putIfAbsent("out_trade_no", number);
            result.putIfAbsent("out_refund_no", number);
            result.putIfAbsent("transaction_id", "wx-"+number.substring("order-".length()));
            result.putIfAbsent("refund_id", "refund-"+number);
            result.putIfAbsent("amount", JSON.parseObject("{\"total\":2500,\"refund\":2500,\"currency\":\"CNY\"}"));
            return result.toJSONString();
        }

        @Override public String queryRefund(String number) throws Exception {
            refundQueries++;
            if(refundMissing) throw new com.junzhou.exception.WechatApiException(404,"RESOURCE_NOT_EXISTS");
            if(refundTimesOut) throw new java.net.SocketTimeoutException("Uncertain query");
            return refundResponse(number);
        }

        @Override public JSONObject queryOrder(String number) {
            paymentQueries++;
            if(duringPaymentQuery!=null) duringPaymentQuery.run();
            if(paymentQueryFails) throw new com.junzhou.exception.WechatApiException(0,"TIMEOUT");
            return queriedPayment;
        }
        @Override public void closeOrder(String number) { closeCalls++; }

        @Override
        public String refund(String number, String refundNumber, BigDecimal refund, BigDecimal total) throws Exception {
            refundCalls++;
            if (!number.equals(refundNumber) || refund.compareTo(new BigDecimal("25.00")) != 0
                    || total.compareTo(new BigDecimal("25.00")) != 0) {
                throw new IllegalArgumentException("Incorrect refund identity or amount");
            }
            if (refundTimesOut) {
                throw new java.net.SocketTimeoutException("Provider may have accepted refund before timeout");
            }
            return refundResponse(number);
        }

        @Override
        public JSONObject pay(String number, BigDecimal total, String description, String openid) {
            if (!"order-10".equals(number) || !"openid-42".equals(openid)
                    || total.compareTo(new BigDecimal("25.00")) != 0) {
                throw new IllegalArgumentException("Incorrect order or payer passed to WeChat");
            }
            if (alreadyPaid) {
                return JSON.parseObject("{\"code\":\"ORDERPAID\",\"message\":\"订单已支付\"}");
            }
            return JSON.parseObject("{\"nonceStr\":\"test-nonce\",\"timeStamp\":\"1700000000\","
                    + "\"signType\":\"RSA\",\"paySign\":\"test-signature\",\"package\":\"prepay_id=test-prepay\"}");
        }
    }

    @TestConfiguration
    @EnableTransactionManagement
    @ComponentScan(basePackages = "com.junzhou.controller", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = org.springframework.context.annotation.FilterType.REGEX,
                    pattern = {"com\\.junzhou\\.controller\\.notify\\..*", "com\\.junzhou\\.controller\\.admin\\.OrderController"}))
    @org.springframework.context.annotation.Import({com.junzhou.service.impl.DiningServiceImpl.class,
        com.junzhou.controller.admin.DiningController.class,com.junzhou.controller.user.DiningController.class})
    static class PaymentTestConfiguration {
        @Bean DiningMapper diningMapper(SqlSessionFactory f) { f.getConfiguration().addMapper(DiningMapper.class); return new SqlSessionTemplate(f).getMapper(DiningMapper.class); }

        @Bean com.junzhou.service.StoreSettingsService storeSettingsService() {
            return new com.junzhou.service.impl.StoreSettingsServiceImpl();
        }
        @Bean com.junzhou.mapper.StoreSettingsMapper storeSettingsMapper(SqlSessionFactory f) {
            f.getConfiguration().addMapper(com.junzhou.mapper.StoreSettingsMapper.class);
            return new SqlSessionTemplate(f).getMapper(com.junzhou.mapper.StoreSettingsMapper.class);
        }
        @Bean RedisTemplate<String,Object> redisTemplate() {
            RedisTemplate<String,Object> redis = org.mockito.Mockito.mock(RedisTemplate.class,
                    org.mockito.Mockito.RETURNS_DEEP_STUBS);
            org.mockito.Mockito.when(redis.opsForValue().get(org.mockito.ArgumentMatchers.anyString())).thenReturn(null);
            return redis;
        }

        @Bean
        DataSource dataSource() {
            JdbcDataSource source = new JdbcDataSource();
            source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1");
            return source;
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource source) throws Exception {
            SqlSessionFactoryBean factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            org.apache.ibatis.session.Configuration config = new org.apache.ibatis.session.Configuration();
            config.setMapUnderscoreToCamelCase(true);
            config.setCacheEnabled(false);
            config.addMapper(UserMapper.class);
            config.addMapper(AddressBookMapper.class);
            config.addMapper(EmployeeMapper.class);
            config.addMapper(AdminSessionMapper.class);
            config.addMapper(DishMapper.class);
            config.addMapper(SetmealMapper.class);
            config.addMapper(RefundRequestMapper.class);
            factory.setConfiguration(config);
            // Match production's eager PageHelper setup before requests run concurrently.
            PageInterceptor pageInterceptor = new PageInterceptor();
            java.util.Properties pageProperties = new java.util.Properties();
            pageProperties.setProperty("helperDialect", "mysql");
            pageInterceptor.setProperties(pageProperties);
            factory.setPlugins(pageInterceptor);
            factory.setMapperLocations(new ClassPathResource("mapper/OrderMapper.xml"), new ClassPathResource("mapper/RefundRequestMapper.xml"),
                    new ClassPathResource("mapper/OrderDetailMapper.xml"), new ClassPathResource("mapper/ShoppingCartMapper.xml"),
                    new ClassPathResource("mapper/DishMapper.xml"), new ClassPathResource("mapper/SetmealMapper.xml"),
                    new ClassPathResource("mapper/SetmealDishMapper.xml"));
            return factory.getObject();
        }

        @Bean com.junzhou.payment.LegacySystemScope systemScope(SqlSessionFactory f) {
            f.getConfiguration().addMapper(com.junzhou.mapper.TenantScopeMapper.class);
            return new com.junzhou.payment.LegacySystemScope(new com.junzhou.service.impl.TenantScopeServiceImpl(new SqlSessionTemplate(f).getMapper(com.junzhou.mapper.TenantScopeMapper.class)));
        }
        @Bean com.junzhou.mapper.PaymentAccountMapper paymentAccountMapper(SqlSessionFactory f) {
            f.getConfiguration().addMapper(com.junzhou.mapper.PaymentAccountMapper.class);
            return new SqlSessionTemplate(f).getMapper(com.junzhou.mapper.PaymentAccountMapper.class);
        }
        @Bean com.junzhou.service.PaymentAccountService paymentAccounts(com.junzhou.mapper.PaymentAccountMapper mapper,WeChatProperties p,TestWeChatPayUtil provider) {
            return new com.junzhou.service.impl.PaymentAccountServiceImpl(mapper,p,provider);
        }
        @Bean OrderMapper orderMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(OrderMapper.class); }
        @Bean OrderDetailMapper orderDetailMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(OrderDetailMapper.class); }
        @Bean ShoppingCartMapper shoppingCartMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(ShoppingCartMapper.class); }
        @Bean AddressBookMapper addressBookMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(AddressBookMapper.class); }
        @Bean UserMapper userMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(UserMapper.class); }
        @Bean EmployeeMapper employeeMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(EmployeeMapper.class); }
        @Bean AdminSessionMapper adminSessionMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(AdminSessionMapper.class); }
        @Bean DishMapper dishMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(DishMapper.class); }
        @Bean SetmealMapper setmealMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(SetmealMapper.class); }
        @Bean SetmealDishMapper setmealDishMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(SetmealDishMapper.class); }
        @Bean RefundRequestMapper refundRequestMapper(SqlSessionFactory f) { return new SqlSessionTemplate(f).getMapper(RefundRequestMapper.class); }
        @Bean RefundTransactionService refundTransactions() { return new com.junzhou.service.impl.RefundTransactionServiceImpl(); }
        @Bean PaymentRecoveryService refundWorker() { return new com.junzhou.service.impl.PaymentRecoveryServiceImpl(); }
        @Bean PaymentLifecycleService paymentLifecycleService() { return new com.junzhou.service.impl.PaymentLifecycleServiceImpl(); }
        @Bean WeChatNotificationService weChatNotificationService(WeChatProperties properties) { return new com.junzhou.service.impl.WeChatNotificationServiceImpl(properties); }
        @Bean TestWeChatPayUtil weChatPayUtil() { return new TestWeChatPayUtil(); }
        @Bean RestTemplate mapRestTemplate() { return new RestTemplate(); }
        @Bean DeliveryRangeService deliveryRangeService(RestTemplate client) {
            ShopProperties properties = new ShopProperties();
            properties.setAddress("北京市海淀区上地十街10号");
            properties.setBaiduAk("test-ak");
            return new DeliveryRangeServiceImpl(properties, client);
        }

        @Bean
        WeChatProperties weChatProperties() {
            WeChatProperties properties = new WeChatProperties();
            properties.setApiV3Key(API_KEY);
            properties.setAppid("test-app");
            properties.setMchid("test-merchant");
            return properties;
        }

        @Bean
        JwtProperties jwtProperties() {
            JwtProperties properties = new JwtProperties();
            properties.setUserSecretKey(JWT_SECRET);
            properties.setUserTokenName("authentication");
            properties.setAdminSecretKey(JWT_SECRET);
            properties.setAdminTokenName("token");
            properties.setAdminTtl(60000L);
            return properties;
        }
    }
}
