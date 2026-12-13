const {readGoodsPage, shelfFilters} = require('../../services/goods-feed.js');
const {readPage, withPageReads, invalidatePageRead} = require('../../services/page-read.js');
const util = require('../../utils/util.js');
const api = require('../../config/api.js');
const {performPageAction} = require('../../services/page-action.js');

Page(
    withPageReads({
        /** 触底时读取下一页, 不重复正在读取的页码. */
        onReachBottom() {
            if (this.data.searchStatus) return this.getGoodsList(false);
        },
        data: {
            keyword: '',
            searchStatus: false,
            goodsList: [],
            helpKeyword: [],
            historyKeyword: [],
            categoryFilter: false,
            filterCategory: [],
            defaultKeyword: {},
            hotKeyword: [],
            page: 1,
            size: 20,
            currentSortType: 'id',
            currentSortOrder: 'desc',
            categoryId: 0,
        },
        //事件处理函数
        closeSearch() {
            wx.navigateBack();
        },
        /** 清空关键词并恢复搜索建议状态. */
        clearKeyword() {
            invalidatePageRead(this, 'GoodsList');
            invalidatePageRead(this, 'SearchHelper');
            this.setData({
                keyword: '',
                searchStatus: false,
                helpKeyword: [],
                goodsList: [],
            });
        },
        /** 初始化商品搜索状态并读取页面所需数据. */
        onLoad(options) {
            this.getSearchKeyword();
            if (options && options.keyword) {
                this.getSearchResult(options.keyword);
            }
        },

        /** 读取默认搜索词、热门关键词和搜索历史. */
        getSearchKeyword() {
            readPage(
                this,
                'SearchIndex',
                () => util.request(api.SearchIndex),
                (res) => {
                    if (res.code === 0) {
                        this.setData({
                            historyKeyword: res.data.historyKeywordList,
                            defaultKeyword: res.data.defaultKeyword,
                            hotKeyword: res.data.hotKeywordList,
                        });
                    }
                }
            );
        },

        /** 更新搜索词并按输入刷新联想建议. */
        inputChange(e) {
            invalidatePageRead(this, 'GoodsList');
            this.setData({
                keyword: e.detail.value,
                searchStatus: false,
            });
            this.getHelpKeyword();
        },
        /** 请求与当前输入匹配的搜索建议. */
        getHelpKeyword() {
            readPage(
                this,
                'SearchHelper',
                () => util.request(api.SearchHelper, {keyword: this.data.keyword}),
                (res) => {
                    if (res.code === 0) {
                        this.setData({
                            helpKeyword: res.data,
                        });
                    }
                }
            );
        },
        /** 恢复搜索输入状态并显示搜索建议. */
        inputFocus() {
            invalidatePageRead(this, 'GoodsList');
            this.setData({
                searchStatus: false,
                goodsList: [],
            });

            if (this.data.keyword) {
                this.getHelpKeyword();
            }
        },
        /** 清除当前用户搜索历史并刷新页面展示. */
        clearHistory() {
            return performPageAction(this, {
                canRun: () => this.data.historyKeyword.length > 0,
                request: () => util.request(api.SearchClearHistory, {}),
                onSuccess: () => this.setData({historyKeyword: []}),
            });
        },
        /** 按当前条件分页读取商品搜索商品列表. */
        getGoodsList(reset = true) {
            return readGoodsPage(
                this,
                {
                    keyword: this.data.keyword,
                    sort: this.data.currentSortType,
                    order: this.data.currentSortOrder,
                    categoryId: this.data.categoryId,
                },
                reset
            );
        },
        /** 将点击的建议词设为当前搜索词并执行搜索. */
        onKeywordTap(event) {
            this.getSearchResult(event.currentTarget.dataset.keyword);
        },
        /** 按当前关键词发起商品搜索并更新列表状态. */
        getSearchResult(keyword) {
            invalidatePageRead(this, 'SearchHelper');
            this.setData({
                keyword: String(keyword || '').trim(),
                page: 1,
                categoryId: 0,
                goodsList: [],
            });

            this.getGoodsList();
        },
        ...shelfFilters,
        /** 响应键盘确认并执行当前关键词搜索. */
        onKeywordConfirm(event) {
            this.getSearchResult(event.detail?.value ?? this.data.keyword);
        },
    })
);
