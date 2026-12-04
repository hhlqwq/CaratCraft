"""串联真实后台聚合接口、小程序SKU选择器及购物车/立即购买计价."""

from decimal import Decimal
import json
import os
import secrets
import shutil
import subprocess
import time


def verify_purchase_http(root, fixtures, mysql, image, env, output, docker, sql, call, review_only=False):
    """只写本轮合成商品及账号, 使用实际应用包、HTTP和客户端选择器."""
    admin_token = secrets.token_urlsafe(32)
    sql("INSERT INTO SYS_ORG(ORG_NO,ORG_NAME,STATUS,CREATE_TIME) VALUES('CCHTTP','隔离工作室',1,NOW());"
        "INSERT INTO SYS_USER(USER_ID,USER_NAME,REAL_NAME,SEX,ORG_NO,STATUS,ACCOUNT_TYPE,PASSWORD_CHANGE_REQUIRED,CREATE_TIME) "
        "VALUES('cc-test-shop','cc-test-shop','隔离商家',0,'CCHTTP',1,'MERCHANT_ADMIN',0,NOW());"
        "UPDATE mall_goods SET scope_org_no='CCHTTP' WHERE id=1999105;")
    sql("INSERT INTO SYS_USER_TOKEN(USER_ID,TOKEN,EXPIRE_TIME,UPDATE_TIME) VALUES('cc-test-shop','"
        + admin_token + "',DATE_ADD(NOW(),INTERVAL 1 HOUR),NOW())")
    env = {**env, "CARATCRAFT_DEFAULT_BUSINESS_ORG": "CCHTTP"}
    arguments = ["--network", "container:" + mysql, "--memory", "768m", "--mount",
                 "type=bind,source=" + str(root / "backend/platform-admin/target/platform-admin.jar")
                 + ",target=/app/admin.jar,readonly"]
    for name in ("JWT_SECRET", "MYSQL_HOST", "MYSQL_PORT", "MYSQL_DATABASE", "MYSQL_USERNAME",
                 "MYSQL_PASSWORD", "REDIS_HOST", "REDIS_PORT", "REDIS_PASSWORD", "SPRING_PROFILES_ACTIVE",
                 "CARATCRAFT_DEFAULT_BUSINESS_ORG"):
        arguments.extend(["--env", name])
    admin = fixtures.start("caratcraft-admin-" + fixtures.run_id,
                           [*arguments, image, "java", "-Xmx384m", "-jar", "/app/admin.jar"], env)
    cases = []

    def request(path, body=None, expected=200, management=False, auth_token=None):
        """同时检查传输状态和业务码, 不将HTTP成功误当业务成功."""
        options = ({"base_url": "http://127.0.0.1:8080/platform-framework", "auth_token": admin_token}
                   if management else {})
        if auth_token is not None:
            options["auth_token"] = auth_token
        status, response = call(path, body, **options)
        assert status == expected, (path, status, response.get("msg"))
        assert response["code"] == (0 if expected == 200 else expected), (path, response)
        cases.append({"path": path.split('?')[0], "status": status})
        return response.get("data")

    def write_report():
        """记录本次真实HTTP验证完成的项目与隔离边界."""
        (output / "purchase-http.json").write_text(json.dumps(
            {"tests": len(cases), "passed": len(cases), "cases": cases,
             "browserAcceptance": False, "realPayment": False}, ensure_ascii=False, indent=4), encoding="utf-8")
        print("真实商品维护到购买链路通过: " + str(len(cases)) + "项", flush=True)

    try:
        for attempt in range(90):
            try:
                status, _ = call("/internal/health/ready", authenticated=False,
                                 base_url="http://127.0.0.1:8080/platform-framework")
                if status == 200:
                    break
            except (ConnectionError, TimeoutError, json.JSONDecodeError):
                pass
            if attempt % 10 == 0:
                print("隔离管理端启动进度: " + str(attempt * 2) + "秒", flush=True)
            time.sleep(2)
        else:
            raise RuntimeError("隔离管理端未就绪, 详见admin.log")
        template = request("/mall/goods/aggregate/1999105", management=True)
        goods = template["goods"]
        goods.update(id=None, primaryProductId=None, name="隔离HTTP具名SKU商品", goodsSn="HTTP-ONLY",
                     goodsNumber=8, retailPrice="88.50", isOnSale=1, isDelete=0,
                     pearlSource="FRESHWATER", jewelryType="NECKLACE")
        sql("INSERT INTO mall_specification(id,name,sort_order) VALUES(19001,'隔离颜色',1)")
        aggregate = {"goods": goods, "attributes": [], "gallery": [],
                     "specs": [{"specificationId": 19001, "values": [{"value": "白色"}, {"value": "金色"}]}],
                     "skuList": [{"goodsSpecificationIds": "19001:白色", "goodsNumber": 8,
                                  "retailPrice": "88.50", "goodsSn": "HTTP-WHITE"},
                                 {"goodsSpecificationIds": "19001:金色", "goodsNumber": 0,
                                  "retailPrice": "99.00", "goodsSn": "HTTP-GOLD"}]}
        goods_id = request("/mall/goods/aggregate/save", aggregate, management=True)
        detail = request("/app/goods/detail?id=" + str(goods_id), {})
        script = (
            "const fs=require('node:fs'); const sku=require(process.env.CARATCRAFT_SKU_MODULE);"
            "const d=JSON.parse(fs.readFileSync(0,'utf8')); const groups=d.specificationList;"
            "const index=sku.prepare(d.productList,groups);"
            "const ids=groups.map(g=>String(g.valueList.find(v=>v.value==='白色').id));"
            "const selected=sku.findProduct(index,ids);"
            "process.stdout.write(JSON.stringify({id:selected.id,stock:sku.availableStock(selected),"
            "price:selected.retailPrice}));"
        )
        node = shutil.which("node")
        if node is None:
            raise RuntimeError("未找到Node命令, 无法执行真实小程序SKU选择器")
        node_env = os.environ.copy()
        node_env["CARATCRAFT_SKU_MODULE"] = str(root / "apps/miniapp/services/goods-sku.js")
        selected_result = subprocess.run(
            [node, "-e", script], env=node_env,
            input=json.dumps(detail), text=True, encoding="utf-8", capture_output=True)
        if selected_result.returncode:
            raise RuntimeError("小程序SKU选择器执行失败: " + selected_result.stderr.strip())
        selected = json.loads(selected_result.stdout)
        assert selected["stock"] == 8 and Decimal(str(selected["price"])) == Decimal("88.50")
        cases.append({"name": "actual_miniapp_sku_selector", "status": "passed"})
        product_id = selected["id"]
        purchase = {"goodsId": goods_id, "productId": product_id, "number": 2}
        request("/app/cart/add", purchase)
        edited = request("/mall/goods/aggregate/" + str(goods_id), management=True)
        for sku in edited["skuList"]:
            sku["goodsNumber"] = None
            if sku["id"] == product_id:
                sku["retailPrice"] = "95.25"
        request("/mall/goods/aggregate/update", edited, management=True)
        for kind in ("cart", "buy"):
            context = request("/app/buy/add", purchase) if kind == "buy" else {}
            checkout = request("/app/cart/checkout?type=" + kind + "&couponId=0&checkoutId="
                               + context.get("checkoutId", ""), {})
            line = checkout["checkedGoodsList"][0]
            assert line["productId"] == product_id and line["number"] == 2
            assert Decimal(str(line["retailPrice"])) * line["number"] == Decimal("190.50")
        contact_mode = checkout["commerceMode"] == "CONTACT"
        sql("INSERT INTO mall_user_coupon(coupon_id,user_id,add_time,coupon_status,source_key) "
            "SELECT id,9000001,NOW(),1,'WELCOME_V1' FROM mall_coupon WHERE send_type=8 ORDER BY id DESC LIMIT 1")
        welcome = next(c for c in request("/app/coupon/list", {}) if c["sourceKey"] == "WELCOME_V1")
        coupon_id = welcome["userCouponId"]
        below = request("/app/buy/add", purchase)
        below_route = "/app/cart/checkout?type=buy&couponId=" + str(coupon_id) + "&checkoutId="
        if contact_mode:
            preliminary = request(below_route + below["checkoutId"], {})
            assert preliminary["checkedAddress"] == {} and preliminary["paymentAvailable"] is False
            assert Decimal(str(preliminary["couponPrice"])) == 0
        else:
            request(below_route + below["checkoutId"], {}, expected=400)
        above = request("/app/buy/add", {**purchase, "number": 3})
        route = "/app/cart/checkout?type=buy&couponId=" + str(coupon_id) + "&checkoutId=" + above["checkoutId"]
        discount = request(route, {})
        assert Decimal(str(discount["couponPrice"])) == (0 if contact_mode else Decimal("10.00"))
        sql("UPDATE mall_user_coupon SET add_time=DATE_SUB(NOW(), INTERVAL 4 MONTH) WHERE id=" + str(coupon_id))
        expired = next(c for c in request("/app/coupon/list", {}) if c["userCouponId"] == coupon_id)
        assert expired["couponStatus"] == 3
        request(route, {}, expected=200 if contact_mode else 400)
        request("/app/cart/add", {**purchase, "number": 9}, expected=400)
        request("/app/buy/add", {**purchase, "goodsId": 1999105}, expected=400)
        empty_sku = next(sku for sku in detail["productList"] if sku["id"] != product_id)
        request("/app/buy/add", {**purchase, "productId": empty_sku["id"]}, expected=400)
        assert sql("SELECT goods_number FROM mall_product WHERE id=" + str(product_id)) == "8"
        cases.append({"name": "cart_and_buy_do_not_consume_stock", "status": "passed"})
        address = request("/app/address/save", {
            "userName": "隔离收货人", "provinceName": "隔离省", "cityName": "隔离市",
            "countyName": "隔离区", "detailInfo": "仅供测试的地址", "telNumber": "13800000000"})
        assert address["userId"] == 9_000_001 and address["isDefault"] == 0
        address_id = address["id"]
        owned = request("/app/address/detail?id=" + str(address_id), {})
        assert owned["id"] == address_id
        request("/app/address/save", {"userName": "不完整输入"}, expected=400)
        oversized = {key: address[key] for key in (
            "id", "userName", "telNumber", "provinceName", "cityName", "countyName", "detailInfo")}
        request("/app/address/save", {**oversized, "userName": "测" * 51, "isDefault": False}, expected=400)
        sql("UPDATE mall_address SET user_id=9000002 WHERE id=" + str(address_id))
        request("/app/address/detail?id=" + str(address_id), {}, expected=403)
        request("/app/address/delete", {"id": address_id}, expected=404)
        sql("UPDATE mall_address SET user_id=9000001 WHERE id=" + str(address_id))
        request("/app/address/delete", {"id": address_id})
        assert sql("SELECT COUNT(*) FROM mall_address WHERE id=" + str(address_id)) == "0"
        # 合成账号确认本轮初始化实际发布的版本, 不重复插入或改写正式正文.
        sql("INSERT INTO CC_LEGAL_ACCEPTANCE(user_id,kind,version) "
            "SELECT 9000001,kind,published_version FROM CC_LEGAL_HEAD "
            "WHERE kind IN('TERMS','PRIVACY') AND published_version>0;")
        address = request("/app/address/save", {"userName": "隔离订单收货人", "provinceName": "隔离省",
            "cityName": "隔离市", "countyName": "隔离区", "detailInfo": "仅供下单测试", "telNumber": "13800000000"})
        cart_checkout = request("/app/cart/checkout?type=cart&addressId=" + str(address["id"]), {})
        submit = {"addressId": address["id"], "type": "cart", "requestKey": "http_frozen_items_001",
                  "expectedActualPrice": cart_checkout["actualPrice"],
                  "expectedItems": [{"goodsId": goods_id, "productId": product_id, "number": purchase["number"]}]}
        changed = dict(submit, expectedItems=[{"goodsId": goods_id, "productId": empty_sku["id"], "number": purchase["number"]}])
        if contact_mode:
            request("/app/order/submit", submit, expected=400)
            intent = {"type": "cart", "requestKey": submit["requestKey"], "phone": "13800000000",
                      "consent": True, "expectedAmount": submit["expectedActualPrice"], "items": submit["expectedItems"]}
            request("/app/purchase-intent", {**intent, "consent": False}, expected=400)
            created = request("/app/purchase-intent", intent)
            assert request("/app/purchase-intent", intent)["id"] == created["id"]
            assert created["status"] == "PENDING"
            assert sql("SELECT goods_number FROM mall_product WHERE id=" + str(product_id)) == "8"
        else:
            request("/app/order/submit", changed, expected=409)
            created = request("/app/order/submit", submit)
            retried = request("/app/order/submit", submit)
            assert created["orderInfo"]["id"] == retried["orderInfo"]["id"]
            request("/app/order/submit", changed, expected=400)
            assert int(sql("SELECT goods_number FROM mall_product WHERE id=" + str(product_id))) == 8 - purchase["number"]
        orders = request("/app/order/list?page=1&size=1", {})
        order_count = int(not contact_mode)
        assert orders["total"] == order_count and len(orders["records"]) == order_count
        assert orders["current"] == 1 and orders["size"] == 1
        request("/app/feedback/save", {"index": 1, "content": "  隔离反馈😀  "})
        assert sql("SELECT mobile FROM mall_feedback WHERE user_id=9000001 AND content='隔离反馈😀'") == ""
        request("/app/goods/questions", {"goodsId": goods_id, "question": "隔离商品提问"})
        questions = request("/app/goods/questions?goodsId=" + str(goods_id))
        assert questions["total"] == 0
        question = sql("SELECT id FROM CC_GOODS_QUESTION WHERE goods_id=" + str(goods_id) + " AND status='PENDING'")
        request("/mall/goodsissue/buyer-questions/review",
                {"id": int(question), "action": "PUBLISH", "answer": "隔离商家回复"}, management=True)
        visible = request("/app/goods/questions?goodsId=" + str(goods_id))
        assert visible["total"] == 1 and visible["records"][0]["answer"] == "隔离商家回复"
        request("/mall/goodsissue/buyer-questions/review",
                {"id": int(question), "action": "HIDE"}, management=True)
        assert request("/app/goods/questions?goodsId=" + str(goods_id))["total"] == 0
        request("/app/feedback/save", {"index": 0, "mobile": "13800000000", "content": "无效分类"}, expected=400)
        request("/app/feedback/save", {"index": 1, "mobile": "123", "content": "无效号码"}, expected=400)
        assert sql("SELECT COUNT(*) FROM mall_feedback WHERE user_id=9000001 AND status=0 AND feed_type=1 AND content='隔离反馈😀'") == "1"
        if review_only:
            write_report()
            return
        sql("DELETE FROM mall_footprint WHERE user_id IN(9000001,9000002)")
        sql("INSERT INTO mall_footprint(id,user_id,goods_id,add_time) VALUES"
            f"(19950101,9000001,{goods_id},1735749000),(19950102,9000001,{goods_id},1735749000),"
            f"(19950103,9000001,1999105,1735749000),(19950104,9000002,{goods_id},1735749000)")
        footprints = request("/app/footprint/list?page=1&size=1", {})
        next_footprints = request("/app/footprint/list?page=2&size=1", {})
        assert footprints["total"] == next_footprints["total"] == 2
        assert footprints["records"][0]["id"] == 19950103 and next_footprints["records"][0]["id"] == 19950102
        sql("UPDATE mall_footprint SET referrer=9000001 WHERE id=19950102")
        shared = request("/app/footprint/sharelist?page=1&size=20", {})["data"]
        assert [(row["id"], row["nickname"]) for row in shared] == [(19950102, "隔离HTTP用户")]
        request("/app/footprint/list?page=1&size=101", {}, expected=400)
        request("/app/footprint/delete?footprintId=19950104", {}, expected=404)
        request("/app/footprint/delete?footprintId=19950102", {})
        assert sql(f"SELECT COUNT(*) FROM mall_footprint WHERE user_id=9000001 AND goods_id={goods_id}") == "0"
        assert sql("SELECT COUNT(*) FROM mall_footprint WHERE id=19950104") == "1"
        goods_page = request("/custom/configuration/goods?page=1&size=1", management=True)
        assert len(goods_page["records"]) == 1 and goods_page["total"] >= 1
        assert set(goods_page["records"][0]) == {"id", "name"}
        request("/custom/configuration/goods?page=1&size=101", expected=400, management=True)
        catalog = root / "backend/platform-biz/src/main/resources/catalog/customer-material-catalog.json"
        expected_count = len(json.loads(catalog.read_text("utf-8"))["options"])
        page_size = 100
        options_url = "/custom/configuration/options?goodsId=1999105&keyword=client-"
        first = request(f"{options_url}&page=1&size={page_size}", management=True)
        second = request(f"{options_url}&page=2&size={page_size}", management=True)
        assert first["total"] == second["total"] == expected_count
        assert len(first["records"]) == min(expected_count, page_size)
        assert len(second["records"]) == min(max(expected_count - page_size, 0), page_size)
        page_records = first["records"] + second["records"]
        assert len({row["id"] for row in page_records}) == len(page_records)
        assert all(row["enabled"] == 0 for row in page_records)
        request("/custom/configuration/options?goodsId=1999105&page=0&size=20", expected=400, management=True)
        write_report()
    finally:
        result = docker(["logs", admin], check=False)
        (output / "admin.log").write_text(result.stdout + result.stderr, encoding="utf-8")
