<template>
    <section class="product-editor">
        <div class="product-editor-actions">
            <el-button @click="returnToList">返回列表</el-button>
            <div>
                <el-button :aria-expanded="advanced" @click="toggleAdvanced">{{ advanced ? '收起更多设置' : '更多设置' }}</el-button>
                <el-button :disabled="loading" :aria-expanded="previewOpen" @click="previewOpen = !previewOpen">{{ previewOpen ? '收起手机预览' : '打开手机预览' }}</el-button>
                <el-button
                    v-if="!disabled"
                    type="primary"
                    :disabled="
                        videoUploading ||
                        imageUploading ||
                        imageJobs.length > 0 ||
                        loading ||
                        optionsLoading ||
                        !!loadError ||
                        !!optionsError
                    "
                    :loading="saving"
                    @click="dataFormSubmit"
                    >{{ isTemplate ? '保存模板资料' : form.goods.isOnSale === 1 ? '保存修改' : '保存草稿' }}</el-button
                >
            </div>
        </div>
        <el-alert
            v-if="loadError || optionsError"
            :title="loadError || optionsError"
            type="error"
            :closable="false"
        >
            <el-button :disabled="loading || optionsLoading" @click="retryLoad">重新加载</el-button>
        </el-alert>
        <div class="product-workspace" :class="{'with-preview': previewOpen && !loading && !loadError}">
        <div class="product-fields">
        <el-tabs
            v-loading="loading"
            :inert="saving || loading"
            v-model="activeTab"
            type="border-card"
        >
            <el-tab-pane label="图片与商品内容" name="base">
                <el-alert
                    v-if="!disabled && !isTemplate && form.goods.isOnSale !== 1"
                    title="上架前补齐实拍主图、珍珠来源、品类和销售规格。未填完整可先存草稿。"
                    type="info"
                    :closable="false"
                    class="mb10"
                />
                <el-form :model="form.goods" :rules="dataRule" ref="dataForm" label-position="top">
                    <div class="product-basics">
                        <div class="product-identity">
                    <el-row :gutter="20">
                        <el-col :xs="24" :sm="12" :lg="8">
                            <el-form-item label="商品名称" prop="name">
                                <el-input
                                    v-model="form.goods.name"
                                    :disabled="disabled"
                                    placeholder="商品名称"
                                ></el-input>
                            </el-form-item>
                        </el-col>
                        <el-col :xs="24" :sm="12" :lg="8">
                            <el-form-item label="商品分类" prop="categoryId">
                                <el-select
                                    v-model="form.goods.categoryId"
                                    :disabled="disabled"
                                    filterable
                                    placeholder="请选择"
                                >
                                    <el-option
                                        v-for="item in selectableCategories"
                                        :key="item.id"
                                        :label="item.categoryLabel"
                                        :disabled="item.unavailable"
                                        :value="item.id"
                                    ></el-option>
                                </el-select>
                            </el-form-item>
                        </el-col>
                        <el-col :xs="24" :sm="12" :lg="8">
                            <el-form-item label="品牌" prop="brandId">
                                <el-select
                                    v-model="form.goods.brandId"
                                    :disabled="disabled"
                                    filterable
                                    clearable
                                    placeholder="请选择"
                                >
                                    <el-option
                                        v-for="item in brandOptions"
                                        :key="item.id"
                                        :label="item.name"
                                        :value="item.id"
                                    ></el-option>
                                </el-select>
                            </el-form-item>
                        </el-col>
                    </el-row>
                    <el-row :gutter="20">
                        <el-col :xs="24" :sm="12" :lg="8">
                            <el-form-item label="商品编码" prop="goodsSn">
                                <el-input
                                    v-model="form.goods.goodsSn"
                                    :disabled="disabled"
                                    placeholder="商品编码"
                                ></el-input>
                            </el-form-item>
                        </el-col>
                        <el-col v-if="!isTemplate" :xs="24" :sm="12" :lg="8">
                            <el-form-item label="库存" prop="goodsNumber">
                                <el-input-number
                                    v-model="form.goods.goodsNumber"
                                    :disabled="disabled"
                                    :min="0"
                                    controls-position="right"
                                ></el-input-number>
                            </el-form-item>
                        </el-col>
                        <el-col :xs="24" :sm="12" :lg="8">
                            <el-form-item :label="isTemplate ? '加工参考价（元）' : '零售价格（元）'" prop="retailPrice">
                                <money-input
                                    v-model="form.goods.retailPrice"
                                    :disabled="disabled"
                                    :min="0"

                                    controls-position="right"
                                ></money-input>
                                <span v-if="isTemplate" class="editor-help">材料按实际搭配计价，顾客以正式报价为准。</span>
                            </el-form-item>
                        </el-col>
                    </el-row>
                    <el-row v-if="!isTemplate" v-show="advanced" :gutter="20">
                        <el-col :xs="24" :sm="12" :lg="8">
                            <el-form-item label="市场价" prop="marketPrice">
                                <money-input
                                    v-model="form.goods.marketPrice"
                                    :disabled="disabled"
                                    :min="0"

                                    controls-position="right"
                                ></money-input>
                            </el-form-item>
                        </el-col>
                        <el-col :xs="24" :sm="12" :lg="8">
                            <el-form-item label="销售状态">
                                <span
                                    >{{ form.goods.isOnSale === 1 ? '已上架' : '草稿／下架' }} ·
                                    在商品列表调整</span
                                >
                            </el-form-item>
                        </el-col>
                        <el-col :xs="24" :sm="12" :lg="8">
                            <el-form-item label="新品" prop="isNew">
                                <el-radio-group v-model="form.goods.isNew" :disabled="disabled">
                                    <el-radio-button :label="1">是</el-radio-button>
                                    <el-radio-button :label="0">否</el-radio-button>
                                </el-radio-group>
                            </el-form-item>
                        </el-col>
                    </el-row>
                        </div>
                        <div class="product-media">
                    <el-row :gutter="20">
                        <el-col :span="12">
                            <el-form-item label="实物主图" prop="primaryPicUrl">
                                <el-img
                                    v-model="form.goods.primaryPicUrl"
                                    :disabled="disabled"
                                ></el-img>
                            </el-form-item>
                        </el-col>
                        <el-col :span="12">
                            <el-form-item label="列表图" prop="listPicUrl">
                                <el-img
                                    v-model="form.goods.listPicUrl"
                                    :disabled="disabled"
                                ></el-img>
                                <span v-if="!form.goods.listPicUrl">留空沿用主图</span>
                            </el-form-item>
                        </el-col>
                    </el-row>
                        </div>
                    </div>
                    <el-form-item label="商品简介" prop="goodsBrief">
                        <el-input
                            v-model="form.goods.goodsBrief"
                            :disabled="disabled"
                            placeholder="商品简介"
                        ></el-input>
                    </el-form-item>
                    <el-form-item label="商品详情" prop="goodsDesc">
                        <rich-text-editor
                            v-model="form.goods.goodsDesc"
                            :disabled="disabled"
                            placeholder="商品详情"
                        ></rich-text-editor>
                    </el-form-item>
                </el-form>
            </el-tab-pane>

            <el-tab-pane v-if="advanced" label="珍珠参数" name="pearl">
                <el-alert
                    title="上架前请填写珍珠来源和成品品类。实测直径可同时填写上下限，也可在未知时同时留空。"
                    type="info"
                    :closable="false"
                />
                <el-form label-width="110px" class="mt10">
                    <el-row :gutter="20">
                        <el-col :xs="24" :sm="12"
                            ><el-form-item label="珍珠来源"
                                ><el-select
                                    v-model="form.goods.pearlSource"
                                    :disabled="disabled"
                                    clearable
                                    placeholder="请选择来源"
                                    ><el-option label="淡水珍珠" value="FRESHWATER" /><el-option
                                        label="海水珍珠"
                                        value="SEAWATER" /></el-select></el-form-item
                        ></el-col>
                        <el-col :xs="24" :sm="12"
                            ><el-form-item label="成品品类"
                                ><el-select
                                    v-model="form.goods.jewelryType"
                                    :disabled="disabled"
                                    clearable
                                    placeholder="请选择品类"
                                    ><el-option
                                        v-for="item in jewelryTypes"
                                        :key="item.id"
                                        :label="item.name"
                                        :value="item.id" /></el-select></el-form-item
                        ></el-col>
                        <el-col :xs="24" :sm="12"
                            ><el-form-item label="珍珠品种"
                                ><el-input
                                    v-model="form.goods.pearlVariety"
                                    :disabled="disabled"
                                    maxlength="60"
                                    placeholder="填写实际品种, 未知可留空" /></el-form-item
                        ></el-col>
                        <el-col :xs="24" :sm="12"
                            ><el-form-item label="产地"
                                ><el-input
                                    v-model="form.goods.pearlOrigin"
                                    :disabled="disabled"
                                    maxlength="100"
                                    placeholder="填写已确认产地, 未知可留空" /></el-form-item
                        ></el-col>
                        <el-col :xs="24" :sm="12"
                            ><el-form-item label="直径下限(mm)"
                                ><el-input
                                    v-model="form.goods.pearlDiameterMin"
                                    :disabled="disabled"
                                    placeholder="最多三位小数, 未知留空" /></el-form-item
                        ></el-col>
                        <el-col :xs="24" :sm="12"
                            ><el-form-item label="直径上限(mm)"
                                ><el-input
                                    v-model="form.goods.pearlDiameterMax"
                                    :disabled="disabled"
                                    placeholder="与下限同时填写或同时留空" /></el-form-item
                        ></el-col>
                        <el-col v-for="item in pearlTextFields" :key="item.key" :xs="24" :sm="12"
                            ><el-form-item :label="item.name"
                                ><el-input
                                    v-model="form.goods[item.key]"
                                    :disabled="disabled"
                                    maxlength="30"
                                    placeholder="以实际商品为准" /></el-form-item
                        ></el-col>
                    </el-row>
                </el-form>
            </el-tab-pane>

            <el-tab-pane v-if="advanced" label="商品视频" name="video">
                <el-alert
                    title="支持30MB以内、60秒以内、1080p以内的H.264 MP4, 可带单声道或双声道AAC-LC音轨. 上传后仍需保存商品. 不支持HEVC和分片MP4, 请先导出兼容格式."
                    type="info"
                    :closable="false"
                />
                <div class="mt10">
                    <input
                        v-if="!disabled"
                        type="file"
                        accept="video/mp4,.mp4"
                        :disabled="videoUploading"
                        @change="uploadVideo"
                        aria-label="选择商品MP4视频"
                    />
                </div>
                <el-progress v-if="videoUploading" class="mt10" :percentage="videoProgress" />
                <p v-if="videoUploading">
                    {{
                        videoProgress < 100
                            ? '正在上传视频...'
                            : '上传完成, 正在校验视频并写入存储...'
                    }}
                </p>
                <video
                    v-if="form.goods.videoUrl"
                    class="product-video"
                    :src="form.goods.videoUrl"
                    controls
                    preload="metadata"
                />
                <p v-else>尚未设置商品视频</p>
                <el-button
                    v-if="!disabled && form.goods.videoUrl"
                    :disabled="videoUploading"
                    @click="removeVideo"
                    >移除商品视频</el-button
                >
            </el-tab-pane>

            <el-tab-pane v-if="advanced" label="商品参数" name="attr">
                <div class="mb10">
                    <el-button v-if="!disabled" type="primary" size="small" @click="addAttribute"
                        >新增参数</el-button
                    >
                </div>
                <el-table :data="form.attributes" border>
                    <el-table-column label="属性" width="240">
                        <template #default="scope">
                            <el-select
                                v-model="scope.row.attributeId"
                                :disabled="disabled"
                                filterable
                                placeholder="请选择属性"
                                @change="onAttributeChange(scope.row)"
                            >
                                <el-option
                                    v-for="item in attributeOptions"
                                    :key="item.id"
                                    :label="item.name"
                                    :value="item.id"
                                ></el-option>
                            </el-select>
                        </template>
                    </el-table-column>
                    <el-table-column label="属性值" min-width="280">
                        <template #default="scope">
                            <el-input
                                v-model="scope.row.value"
                                :disabled="disabled"
                                placeholder="请输入属性值"
                            ></el-input>
                        </template>
                    </el-table-column>
                    <el-table-column v-if="!disabled" label="操作" width="100" align="center">
                        <template #default="scope">
                            <el-button type="text" @click="removeAttribute(scope.$index)"
                                >删除</el-button
                            >
                        </template>
                    </el-table-column>
                </el-table>
            </el-tab-pane>

            <el-tab-pane label="详情图片" name="gallery">
                <p>请上传商家拍摄或有权使用的实物照片。</p>
                <div v-if="!disabled" class="gallery-actions">
                    <el-button
                        type="primary"
                        :disabled="imageUploading || saving"
                        @click="$refs.galleryPicker.click()"
                    >
                        批量上传图片
                    </el-button>
                    <el-button :disabled="imageUploading || saving" @click="addGallery">
                        从图片库选择
                    </el-button>
                    <input
                        ref="galleryPicker"
                        type="file"
                        accept="image/jpeg,image/png,image/gif,image/webp"
                        multiple
                        hidden
                        @change="queueImages($event)"
                    />
                    <input
                        ref="replacementPicker"
                        type="file"
                        accept="image/jpeg,image/png,image/gif,image/webp"
                        hidden
                        @change="queueImages($event, replacementRow)"
                    />
                </div>
                <ul v-if="imageJobs.length" class="gallery-uploads" aria-label="图片上传进度">
                    <li v-for="job in imageJobs" :key="job.id">
                        <span>{{ job.file.name }}</span>
                        <el-progress v-if="!job.error" :percentage="job.progress" />
                        <template v-else>
                            <span role="alert">{{ job.error }}</span>
                            <el-button
                                v-if="job.retryable"
                                size="small"
                                :disabled="imageUploading || saving"
                                @click="retryImage(job)"
                                >重试</el-button
                            >
                            <el-button
                                size="small"
                                :disabled="imageUploading"
                                @click="discardImageJob(job)"
                                >移除</el-button
                            >
                        </template>
                    </li>
                </ul>
                <div
                    class="gallery-grid"
                    :class="{'gallery-grid--readonly': disabled}"
                    @dragover.prevent
                    @drop.prevent="dropGallery"
                >
                    <div v-if="!form.gallery.length" class="gallery-empty">
                        {{ disabled ? '尚未上传详情图片' : '可将实拍照片拖放到此处上传' }}
                    </div>
                    <article
                        v-for="(row, index) in form.gallery"
                        :key="index"
                        class="gallery-tile"
                        :draggable="!disabled && !imageUploading && !saving"
                        @dragstart="startGalleryDrag(index, $event)"
                        @dragend="draggedGalleryIndex = null"
                        @drop.prevent.stop="dropGallery($event, index)"
                    >
                        <div class="gallery-thumbnail">
                            <el-img
                                v-model="row.imgUrl"
                                :disabled="disabled || imageUploading || saving"
                            />
                            <el-tag
                                v-if="row.imgUrl && form.goods.primaryPicUrl === row.imgUrl"
                                size="small"
                                type="success"
                            >
                                主图
                            </el-tag>
                        </div>
                        <el-input
                            v-model="row.imgDesc"
                            :disabled="disabled"
                            placeholder="照片说明"
                        />
                        <div v-if="!disabled" class="gallery-row-actions">
                            <el-button
                                link
                                type="primary"
                                :disabled="
                                    !row.imgUrl ||
                                    saving ||
                                    imageUploading ||
                                    form.goods.primaryPicUrl === row.imgUrl
                                "
                                @click="form.goods.primaryPicUrl = row.imgUrl"
                                >设主图</el-button
                            >
                            <el-button
                                link
                                :disabled="saving || imageUploading"
                                @click="chooseReplacement(row)"
                                >替换</el-button
                            >
                            <el-button
                                link
                                :disabled="saving || imageUploading || index === 0"
                                @click="moveGallery(index, -1)"
                                >前移</el-button
                            >
                            <el-button
                                link
                                :disabled="
                                    saving || imageUploading || index === form.gallery.length - 1
                                "
                                @click="moveGallery(index, 1)"
                                >后移</el-button
                            >
                            <el-button
                                link
                                type="danger"
                                :disabled="saving || imageUploading"
                                @click="removeGallery(index)"
                                >移除</el-button
                            >
                        </div>
                    </article>
                </div>
            </el-tab-pane>

            <el-tab-pane v-if="advanced" label="规格与规格值" name="spec">
                <div class="mb10">
                    <el-button v-if="!disabled" type="primary" size="small" @click="addSpecGroup"
                        >新增规格</el-button
                    >
                    <el-button v-if="!disabled" size="small" @click="rebuildSkuList"
                        >生成销售规格</el-button
                    >
                </div>
                <el-table :data="form.specs" border>
                    <el-table-column label="规格名" width="260">
                        <template #default="scope">
                            <el-select
                                v-model="scope.row.specificationId"
                                :disabled="disabled"
                                filterable
                                placeholder="请选择规格"
                                @change="onSpecificationChange(scope.row)"
                            >
                                <el-option
                                    v-for="item in specificationOptions"
                                    :key="item.id"
                                    :label="item.name"
                                    :value="item.id"
                                ></el-option>
                            </el-select>
                        </template>
                    </el-table-column>
                    <el-table-column label="规格值">
                        <template #default="scope">
                            <div
                                v-for="(value, valueIndex) in scope.row.values"
                                :key="valueIndex"
                                class="spec-value-row"
                            >
                                <el-input
                                    v-model="value.value"
                                    :disabled="disabled"
                                    placeholder="规格值"
                                    class="spec-value-input"
                                ></el-input>
                                <el-img v-model="value.picUrl" :disabled="disabled"></el-img>
                                <el-button
                                    v-if="!disabled"
                                    type="text"
                                    @click="removeSpecValue(scope.row, valueIndex)"
                                    >删除</el-button
                                >
                            </div>
                            <el-button v-if="!disabled" type="text" @click="addSpecValue(scope.row)"
                                >+ 添加规格值</el-button
                            >
                        </template>
                    </el-table-column>
                    <el-table-column v-if="!disabled" label="操作" width="100" align="center">
                        <template #default="scope">
                            <el-button type="text" @click="removeSpecGroup(scope.$index)"
                                >删除</el-button
                            >
                        </template>
                    </el-table-column>
                </el-table>
            </el-tab-pane>

            <el-tab-pane label="销售规格与库存" name="sku">
                <el-alert
                    type="info"
                    :closable="false"
                    show-icon
                    title="规格变更后，点击“生成销售规格”以更新价格和库存选项。"
                ></el-alert>
                <el-table :data="form.skuList" border class="mt10">
                    <el-table-column label="规格组合" min-width="260">
                        <template #default="scope">
                            <el-tag size="small">{{ scope.row.specLabel || '默认规格' }}</el-tag>
                        </template>
                    </el-table-column>
                    <el-table-column label="销售规格编号" width="180">
                        <template #default="scope">
                            <el-input
                                v-model="scope.row.goodsSn"
                                :disabled="disabled"
                                placeholder="销售规格编号"
                            ></el-input>
                        </template>
                    </el-table-column>
                    <el-table-column label="库存" width="240" align="center">
                        <template #default="scope">
                            <el-input-number
                                v-model="scope.row.goodsNumber"
                                :disabled="disabled"
                                :min="0"
                                controls-position="right"
                            ></el-input-number>
                        </template>
                    </el-table-column>
                    <el-table-column v-if="!isTemplate" label="零售价" width="180" align="center">
                        <template #default="scope">
                            <money-input
                                v-model="scope.row.retailPrice"
                                :disabled="disabled"
                                :min="0"

                                controls-position="right"
                            ></money-input>
                        </template>
                    </el-table-column>
                    <el-table-column v-if="!isTemplate" label="市场价" width="180" align="center">
                        <template #default="scope">
                            <money-input
                                v-model="scope.row.marketPrice"
                                :disabled="disabled"
                                :min="0"

                                controls-position="right"
                            ></money-input>
                        </template>
                    </el-table-column>
                </el-table>
            </el-tab-pane>
        </el-tabs>

        </div>
        <aside v-if="previewOpen && !loading && !loadError" class="product-preview-pane" aria-label="商品手机预览">
            <div class="product-preview-heading">
                <strong>小程序实时预览</strong><span>{{ isTemplate ? '定制模板' : '在售成品页面' }}</span>
            </div>
            <goods-mobile-preview :key="form.goods.id || 'draft'" :form="form" :specs="getValidSpecs()"
                :brand="brandOptions.find((item) => item.id === form.goods.brandId)?.name || ''"
                :attributes="attributeOptions" />
        </aside>
        </div>
    </section>
</template>

<script>
import GoodsMobilePreview from './goods-mobile-preview.vue';

export default {
    components: {GoodsMobilePreview},
    /** 初始化当前组件的响应式界面和表单状态. */
    data() {
        return {
            previewOpen: window.matchMedia('(min-width:1180px)').matches,
            advanced: false,
            draggedGalleryIndex: null,
            disabled: false,
            loading: false,
            optionsLoading: false,
            loadError: '',
            optionsError: '',
            saving: false,
            videoUploading: false,
            videoProgress: 0,
            imageUploading: false,
            imageJobs: [],
            replacementRow: null,
            visible: false,
            originalForm: '',
            activeTab: 'base',
            form: this.getDefaultForm(),
            jewelryTypes: [
                {id: 'NECKLACE', name: '项链'},
                {id: 'EARRINGS', name: '耳饰'},
                {id: 'BRACELET', name: '手链'},
                {id: 'RING', name: '戒指'},
            ],
            pearlTextFields: [
                {key: 'pearlShape', name: '形状'},
                {key: 'pearlLuster', name: '光泽'},
                {key: 'pearlBlemish', name: '瑕疵说明'},
            ],
            brandOptions: [],
            categoryOptions: [],
            attributeOptions: [],
            specificationOptions: [],
            dataRule: {
                name: [{required: true, message: '商品名称不能为空', trigger: 'blur'}],
                categoryId: [{required: true, message: '商品分类不能为空', trigger: 'change'}],
                retailPrice: [{required: true, message: '请填写金额', trigger: 'blur'}],
            },
        };
    },
    /** 路由参数限定当前操作的商品, 详情模式为只读. */
    mounted() {
        this.init(this.$route.params.id, this.$route.name === 'mall-goods-detail');
        window.addEventListener('beforeunload', this.warnBeforeUnload);
    },
    /** 只有操作者已改动商品表单且未保存时才提示离开. */
    async beforeRouteLeave(to) {
        if (!this.dirtyForm() || to.name === 'login') {
            return true;
        }
        try {
            await this.$confirm('商品有未保存的修改，是否离开？', '未保存的修改', {
                confirmButtonText: '离开',
                cancelButtonText: '继续编辑',
                type: 'warning',
            });
            return true;
        } catch {
            return false;
        }
    },
    /** 卸载时使所有读取及提交回调失效. */
    beforeUnmount() {
        window.removeEventListener('beforeunload', this.warnBeforeUnload);
        this._editorVersion = (this._editorVersion || 0) + 1;
    },
    computed: {
        /** 仅供新选的分类需可见, 历史商品仍可查看和保留已隐藏的归属. */
        selectableCategories() {
            const byId = new Map(this.categoryOptions.map(item => [Number(item.id), item]));
            const current = Number(this.form.goods.categoryId);
            return this.categoryOptions.map(item => {
                const parent = byId.get(Number(item.parentId));
                const unavailable = Number(item.isShow) === 0 || Number(parent?.isShow) === 0;
                const path = parent ? parent.name + ' / ' + item.name : item.name;
                return {...item, unavailable, categoryLabel: path + (unavailable ? ' (已隐藏)' : '')};
            }).filter(item => !item.unavailable || Number(item.id) === current);
        },
        /** 后台按实际定制关系识别, 未发布模板也不显示零售价. */
        isTemplate() {
            return this.form.purchaseMode === 'CUSTOM';
        },
    },
    methods: {
        /** 只在读入初始值后比较实际表单, 加载失败时不误报脏数据. */
        dirtyForm() {
            return (
                !this.disabled &&
                !this.loading &&
                Boolean(this.originalForm) &&
                (this.imageJobs.length > 0 || this.originalForm !== JSON.stringify(this.form))
            );
        },
        /** 浏览器关闭或刷新时保护未保存商品. */
        warnBeforeUnload(event) {
            if (this.dirtyForm()) {
                event.preventDefault();
                event.returnValue = '';
            }
        },
        /** 返回商品列表, 原筛选与页码由地址恢复. */
        returnToList() {
            return this.$router.push({name: 'mall-goods', query: this.$route.query});
        },
        /** 为每次打开创建独立表单, 保留空值语义. */
        getDefaultForm() {
            return {
                goods: {
                    id: '',
                    categoryId: '',
                    pearlSource: '',
                    jewelryType: '',
                    pearlVariety: '',
                    pearlOrigin: '',
                    pearlShape: '',
                    pearlLuster: '',
                    pearlBlemish: '',
                    pearlDiameterMin: null,
                    pearlDiameterMax: null,
                    videoMediaId: 0,
                    videoUrl: '',
                    goodsSn: '',
                    name: '',
                    brandId: '',
                    goodsNumber: 0,
                    keywords: '',
                    goodsBrief: '',
                    goodsDesc: '',
                    isOnSale: 0,
                    sortOrder: 100,
                    isDelete: 0,
                    counterPrice: 0,
                    extraPrice: 0,
                    isNew: 0,
                    goodsUnit: '件',
                    primaryPicUrl: '',
                    listPicUrl: '',
                    retailPrice: 0,
                    sellVolume: 0,
                    unitPrice: 0,
                    appExclusivePrice: 0,
                    isAppExclusive: 0,
                    isLimited: 0,
                    isHot: 0,
                    marketPrice: 0,
                },
                attributes: [],
                gallery: [],
                specs: [],
                skuList: [],
            };
        },
        /** 每次打开隔离旧商品的读取和保存结果. */
        init(id, disabled) {
            const version = (this._editorVersion = (this._editorVersion || 0) + 1);
            this.loading = !!id;
            this.loadError = '';
            this.optionsError = '';
            this.saving = false;
            this.disabled = !!disabled;
            this.visible = true;
            this.activeTab = 'base';
            this.form = this.getDefaultForm();
            this.originalForm = '';
            this.videoUploading = false;
            this.videoProgress = 0;
            this.imageUploading = false;
            this.imageJobs = [];
            this.replacementRow = null;
            this.form.goods.id = id || '';

            this.$nextTick(() => {
                if (!this.isEditorCurrent(version)) {
                    return;
                }
                this.$refs.dataForm && this.$refs.dataForm.resetFields();
                this.loadOptions(version);
                if (id) {
                    this.loadAggregate(id, version);
                } else {
                    this.originalForm = JSON.stringify(this.form);
                }
            });
        },
        /** 展开低频设置, 收起后回到常用编辑分区. */
        toggleAdvanced() {
            this.advanced = !this.advanced;
            if (!this.advanced && ['pearl', 'video', 'attr', 'spec'].includes(this.activeTab)) {
                this.activeTab = 'base';
            }
        },
        /** 仅当前可见编辑会话接收异步结果. */
        isEditorCurrent(version) {
            return this.visible && version === this._editorVersion;
        },
        /** 读取失败可原地重试, 选项失败不清空已填写的商品正文. */
        retryLoad() {
            if (this.loading || this.optionsLoading || this.saving) {
                return;
            }
            if (this.loadError) {
                this.loadAggregate(this.form.goods.id);
            }
            if (this.optionsError) {
                this.loadOptions();
            }
        },
        /** 完整读取商品选项, 失败时阻止在缺少选项的情况下保存. */
        async loadOptions(version = this._editorVersion) {
            this.optionsLoading = true;
            this.optionsError = '';
            const options = [
                ['category', 'categoryOptions'],
                ['brand', 'brandOptions'],
                ['attribute', 'attributeOptions'],
                ['specification', 'specificationOptions'],
            ];
            try {
                const responses = await Promise.all(
                    options.map(([name]) =>
                        this.$http({url: `/mall/${name}/queryAll`, method: 'get'})
                    )
                );
                if (!this.isEditorCurrent(version)) {
                    return;
                }
                if (responses.some(({data}) => !data || data.code !== 0)) {
                    throw new Error('商品选项加载失败');
                }
                options.forEach(([, field], index) => {
                    this[field] = responses[index].data.data || [];
                });
            } catch (error) {
                if (this.isEditorCurrent(version)) {
                    this.optionsError = '商品选项加载失败, 请重新加载后再保存';
                }
            } finally {
                if (this.isEditorCurrent(version)) {
                    this.optionsLoading = false;
                }
            }
        },
        /** 读取完整聚合, 失败时禁止用默认空白表单覆盖已有商品. */
        async loadAggregate(id, version = this._editorVersion) {
            this.loading = true;
            this.loadError = '';
            try {
                const {data} = await this.$http({
                    url: `/mall/goods/aggregate/${id}`,
                    method: 'get',
                });
                if (!this.isEditorCurrent(version)) {
                    return;
                }
                if (
                    data &&
                    data.code === 0 &&
                    data.data &&
                    String(data.data.goods?.id) === String(id)
                ) {
                    this.form = Object.assign(this.getDefaultForm(), data.data);
                    this.form.goods = Object.assign(
                        this.getDefaultForm().goods,
                        data.data.goods || {}
                    );
                    for (const key of ['categoryId', 'brandId']) {
                        if (!Number(this.form.goods[key])) this.form.goods[key] = '';
                    }
                    if (this.form.goods.listPicUrl === this.form.goods.primaryPicUrl) {
                        this.form.goods.listPicUrl = '';
                    }
                    this.form.attributes = data.data.attributes || [];
                    this.form.gallery = (data.data.gallery || [])
                        .map((item, index) => Object.assign({sortOrder: index + 1}, item))
                        .sort((left, right) => left.sortOrder - right.sortOrder);
                    this.form.specs = data.data.specs || [];
                    this.form.skuList = (data.data.skuList || []).map((item) => ({
                        ...item,
                        specLabel: item.goodsSpecificationIds,
                    }));
                    this.originalForm = JSON.stringify(this.form);
                } else {
                    throw new Error('商品详情加载失败');
                }
            } catch (error) {
                if (this.isEditorCurrent(version)) {
                    this.loadError = '商品详情加载失败, 请重新加载后再保存';
                }
            } finally {
                if (this.isEditorCurrent(version)) {
                    this.loading = false;
                }
            }
        },
        /** 在商品表单中增加一条待填写的属性. */
        addAttribute() {
            this.form.attributes.push({attributeId: '', attributeName: '', value: ''});
        },
        /** 从当前商品表单移除指定属性行. */
        removeAttribute(index) {
            this.form.attributes.splice(index, 1);
        },
        /** 根据选中的属性标识同步其显示名称. */
        onAttributeChange(row) {
            const hit = this.attributeOptions.find((item) => item.id === row.attributeId);
            row.attributeName = hit ? hit.name : '';
        },
        /** 增加一条待填写的商品相册记录. */
        addGallery() {
            if (this.form.gallery.length >= 50) {
                this.$message.warning('每件商品最多添加 50 张详情图片');
                return;
            }
            this.form.gallery.push({
                imgUrl: '',
                imgDesc: '',
                sortOrder: this.form.gallery.length + 1,
            });
        },
        /** 从当前表单移除指定相册记录. */
        removeGallery(index) {
            const row = this.form.gallery[index];
            this.imageJobs = this.imageJobs.filter((job) => job.row !== row);
            this.form.gallery.splice(index, 1);
        },
        /** 将图片移动一位, 保存时按当前列表连续编号. */
        moveGallery(index, distance) {
            const [row] = this.form.gallery.splice(index, 1);
            this.form.gallery.splice(index + distance, 0, row);
        },
        /** 记录待拖动的照片, 同时保留键盘可用的前移后移操作. */
        startGalleryDrag(index, event) {
            if (this.disabled || this.imageUploading || this.saving) {
                return;
            }
            this.draggedGalleryIndex = index;
            event.dataTransfer?.setData('text/plain', String(index));
        },
        /** 拖入本地照片走现有逐张登记, 拖动相册项只修改当前草稿排列. */
        dropGallery(event, target) {
            const files = event.dataTransfer?.files;
            if (files?.length) {
                this.queueImages({target: {files, value: ''}});
            } else if (
                !this.disabled &&
                !this.saving &&
                !this.imageUploading &&
                Number.isInteger(this.draggedGalleryIndex) &&
                Number.isInteger(target)
            ) {
                this.moveGallery(this.draggedGalleryIndex, target - this.draggedGalleryIndex);
            }
            this.draggedGalleryIndex = null;
        },
        /** 保持原图直至替换文件已成功登记. */
        chooseReplacement(row) {
            this.replacementRow = row;
            this.$refs.replacementPicker.click();
        },
        /** 限制单次文件数量, 单独跟踪每张照片的进度及错误. */
        async queueImages(event, row = null) {
            const files = Array.from(event.target.files || []);
            event.target.value = '';
            if (!files.length || this.imageUploading || this.disabled || this.saving) {
                return;
            }
            const available = row ? 1 : Math.min(20, 50 - this.form.gallery.length);
            if (files.length > available) {
                this.$message.warning('每批最多上传 20 张，商品相册最多保留 50 张');
                return;
            }
            const version = this._editorVersion;
            if (row) {
                this.imageJobs = this.imageJobs.filter((job) => job.row !== row);
            }
            this.imageUploading = true;
            try {
                for (const file of files) {
                    if (!this.isEditorCurrent(version)) {
                        break;
                    }
                    const id = (this._imageJobId = (this._imageJobId || 0) + 1);
                    this.imageJobs.push({id, file, row, progress: 0, error: '', retryable: true});
                    await this.sendImage(
                        this.imageJobs.find((job) => job.id === id),
                        version
                    );
                }
            } finally {
                if (this.isEditorCurrent(version)) {
                    this.imageUploading = false;
                }
            }
        },
        /** 用同一张文件明确重试, 成功上传的文件不会重复提交. */
        async retryImage(job) {
            if (this.imageUploading || this.saving) {
                return;
            }
            const version = this._editorVersion;
            this.imageUploading = true;
            try {
                await this.sendImage(job, version);
            } finally {
                if (this.isEditorCurrent(version)) {
                    this.imageUploading = false;
                }
            }
        },
        /** 移除上传任务, 保留已经引用的相册内容. */
        discardImageJob(job) {
            this.imageJobs = this.imageJobs.filter(({id}) => id !== job.id);
        },
        /** 复用图片鉴权和登记接口, 旧表单的迟到响应不会写入新商品. */
        async sendImage(job, version) {
            const {file, row} = job;
            job.progress = 0;
            job.error = '';
            if (
                !/^image\/(jpeg|png|gif|webp)$/.test(file.type) ||
                file.size > 5 * 1024 * 1024 ||
                !file.size
            ) {
                job.retryable = false;
                job.error = '请选择 5 MB 以内的 JPG、PNG、GIF 或 WebP 图片';
                return;
            }
            if (!row && this.form.gallery.length >= 50) {
                job.error = '相册已满，请移除一张后重试';
                return;
            }
            try {
                const body = new FormData();
                body.append('file', file);
                const {data} = await this.$http({
                    url: '/sys/oss/upload',
                    method: 'post',
                    data: body,
                    headers: {'Content-Type': 'multipart/form-data'},
                    loading: false,
                    showError: false,
                    onUploadProgress: ({loaded, total}) => {
                        if (this.isEditorCurrent(version) && total) {
                            job.progress = Math.min(100, Math.round((loaded * 100) / total));
                        }
                    },
                });
                if (!this.isEditorCurrent(version)) {
                    return;
                }
                if (data?.code !== 0 || !data.data?.url) {
                    throw new Error(data?.msg || '上传失败，请重试');
                }
                const url = data.data.url;
                if (row) {
                    if (row.imgUrl && this.form.goods.primaryPicUrl === row.imgUrl) {
                        this.form.goods.primaryPicUrl = url;
                    }
                    row.imgUrl = url;
                } else {
                    this.form.gallery.push({
                        imgUrl: url,
                        imgDesc: '',
                        sortOrder: this.form.gallery.length + 1,
                    });
                }
                this.discardImageJob(job);
            } catch (error) {
                if (this.isEditorCurrent(version)) {
                    job.error = error.response?.data?.msg || '上传失败，请重试';
                }
            }
        },
        /** 增加一组待配置的商品规格. */
        addSpecGroup() {
            this.form.specs.push({
                specificationId: '',
                specificationName: '',
                values: [{value: '', picUrl: ''}],
            });
        },
        /** 移除指定规格组并更新SKU组合. */
        removeSpecGroup(index) {
            this.form.specs.splice(index, 1);
            this.rebuildSkuList();
        },
        /** 同步当前规格定义并更新关联组合. */
        onSpecificationChange(row) {
            const hit = this.specificationOptions.find((item) => item.id === row.specificationId);
            row.specificationName = hit ? hit.name : '';
            this.rebuildSkuList();
        },
        /** 为指定规格组增加一个候选值. */
        addSpecValue(row) {
            row.values.push({value: '', picUrl: ''});
        },
        /** 移除指定规格值并更新SKU组合. */
        removeSpecValue(row, valueIndex) {
            row.values.splice(valueIndex, 1);
            this.rebuildSkuList();
        },
        /** 提取已填写完整且可用于组合生成的规格组. */
        getValidSpecs() {
            return this.form.specs
                .map((spec) => ({
                    specificationId: spec.specificationId,
                    specificationName: spec.specificationName,
                    values: (spec.values || []).filter((value) => value.value),
                }))
                .filter((spec) => spec.specificationId && spec.values.length > 0)
                .sort((left, right) => left.specificationId - right.specificationId);
        },
        /** 先限制组合数量再展开, 避免编辑页创建无限笛卡尔积. */
        buildSpecCombinations(specs) {
            let total = 1;
            for (const spec of specs) {
                if (total > 512 / spec.values.length) {
                    this.$message.error('SKU组合数量不能超过512, 请减少规格值');
                    return [];
                }
                total *= spec.values.length;
            }
            if (!specs.length) {
                return [{key: '', label: '默认规格'}];
            }
            let combos = [{key: '', label: ''}];
            specs.forEach((spec) => {
                const next = [];
                combos.forEach((combo) => {
                    spec.values.forEach((value) => {
                        const keyPart = `${spec.specificationId}:${value.value}`;
                        const labelPart = `${spec.specificationName || spec.specificationId}:${value.value}`;
                        next.push({
                            key: combo.key ? `${combo.key}|${keyPart}` : keyPart,
                            label: combo.label ? `${combo.label} / ${labelPart}` : labelPart,
                        });
                    });
                });
                combos = next;
            });
            return combos;
        },
        /** 根据有效规格重建SKU组合并保留可匹配的编辑值. */
        rebuildSkuList() {
            const specs = this.getValidSpecs();
            const combinations = this.buildSpecCombinations(specs);
            const cache = (this.form.skuList || []).reduce((map, item) => {
                map[item.goodsSpecificationIds] = item;
                return map;
            }, {});
            this.form.skuList = combinations.map((combo) => {
                const hit = cache[combo.key] || {};
                return {
                    goodsSpecificationIds: combo.key,
                    specLabel: combo.label,
                    goodsSn: hit.goodsSn || this.form.goods.goodsSn || '',
                    goodsNumber:
                        hit.goodsNumber != null
                            ? hit.goodsNumber
                            : this.form.goods.goodsNumber || 0,
                    retailPrice:
                        hit.retailPrice != null
                            ? hit.retailPrice
                            : this.form.goods.retailPrice || 0,
                    marketPrice:
                        hit.marketPrice != null
                            ? hit.marketPrice
                            : this.form.goods.marketPrice || 0,
                };
            });
        },
        /** 上传结果只写入发起请求时的商品表单, 切换商品后忽略迟到响应. */
        async uploadVideo(event) {
            const file = event.target.files && event.target.files[0];
            event.target.value = '';
            if (!file || this.videoUploading || this.disabled) {
                return;
            }
            if (!/\.mp4$/i.test(file.name) || file.size > 30 * 1024 * 1024) {
                this.$message.error('请选择30MB以内的MP4视频');
                return;
            }
            const form = this.form;
            this.videoUploading = true;
            this.videoProgress = 0;
            try {
                const body = new FormData();
                body.append('file', file);
                const {data} = await this.$http({
                    url: '/mall/product-video/upload',
                    method: 'post',
                    data: body,
                    headers: {'Content-Type': 'multipart/form-data'},
                    timeout: 120000,
                    showError: false,
                    loading: false,
                    onUploadProgress: (progress) => {
                        if (this.form === form && progress.total) {
                            this.videoProgress = Math.min(
                                100,
                                Math.round((progress.loaded * 100) / progress.total)
                            );
                        }
                    },
                });
                if (this.form !== form) {
                    return;
                }
                if (!data || data.code !== 0) {
                    throw new Error((data && data.msg) || '视频上传失败');
                }
                form.goods.videoMediaId = data.data.id;
                form.goods.videoUrl = data.data.url;
                this.$message.success('视频上传成功, 保存商品后生效');
            } catch (error) {
                if (this.form === form) {
                    this.$message.error(error.message || '视频上传失败, 请重试');
                }
            } finally {
                if (this.form === form) {
                    this.videoUploading = false;
                }
            }
        },
        /** 仅清除商品对媒体的引用, 不删除可能被其他商品引用的存储文件. */
        removeVideo() {
            this.form.goods.videoMediaId = 0;
            this.form.goods.videoUrl = '';
        },
        /** 将可空测量文本转换为数值, 不用最小值补造未知尺寸. */
        measuredDiameter(value) {
            const text = value == null ? '' : String(value).trim();
            if (!text) {
                return null;
            }
            if (!/^\d+(?:\.\d{1,3})?$/.test(text) || Number(text) <= 0 || Number(text) > 3000) {
                throw new Error('珍珠直径需为大于0且不超过3000的毫米数值, 最多三位小数');
            }
            return Number(text);
        },
        /** 整理聚合请求并校验专属分类和尺寸区间, 不修改原始编辑表单. */
        sanitizePayload() {
            const payload = JSON.parse(JSON.stringify(this.form));
            const goods = payload.goods;
            goods.listPicUrl = goods.listPicUrl || goods.primaryPicUrl;
            const specs = this.getValidSpecs();
            const groups = new Set();
            for (const spec of specs) {
                if (
                    groups.has(spec.specificationId) ||
                    spec.values.some(
                        (item) => item.value.includes('|') || item.value !== item.value.trim()
                    ) ||
                    new Set(spec.values.map((item) => item.value)).size !== spec.values.length
                ) {
                    const error = new Error('规格组和值不能重复，规格值不能含首尾空格或竖线');
                    error.tab = 'spec';
                    throw error;
                }
                groups.add(spec.specificationId);
            }
            if (goods.isOnSale === 1 && (!goods.pearlSource || !goods.jewelryType)) {
                const error = new Error('上架前请在珍珠参数中填写珍珠来源和成品品类');
                error.tab = 'pearl';
                throw error;
            }
            goods.pearlDiameterMin = this.measuredDiameter(goods.pearlDiameterMin);
            goods.pearlDiameterMax = this.measuredDiameter(goods.pearlDiameterMax);
            if (
                (goods.pearlDiameterMin === null) !== (goods.pearlDiameterMax === null) ||
                (goods.pearlDiameterMin !== null && goods.pearlDiameterMax < goods.pearlDiameterMin)
            ) {
                throw new Error('直径上下限需同时填写且上限不小于下限, 或同时留空');
            }
            payload.attributes = (payload.attributes || []).filter(
                (item) => item.attributeId && item.value
            );
            payload.gallery = (payload.gallery || [])
                .filter((item) => item.imgUrl)
                .map((item, index) => ({...item, sortOrder: index + 1}));
            payload.specs = this.getValidSpecs();
            payload.skuList = (payload.skuList || []).map((item) => ({
                goodsSpecificationIds: item.goodsSpecificationIds || '',
                goodsSn: item.goodsSn,
                goodsNumber: item.goodsNumber,
                retailPrice: item.retailPrice,
                marketPrice: item.marketPrice,
            }));
            return payload;
        },
        /** 从校验开始锁定提交, 失败保留表单, 旧会话结果不得关闭新商品. */
        async dataFormSubmit() {
            if (
                this.disabled ||
                this.videoUploading ||
                this.imageUploading ||
                this.imageJobs.length > 0 ||
                this.loading ||
                this.optionsLoading ||
                this.loadError ||
                this.optionsError ||
                this.saving
            ) {
                return;
            }
            const version = this._editorVersion;
            this.saving = true;
            try {
                const valid = await this.$refs.dataForm.validate().catch((fields) => {
                    const first = Object.keys(fields || {})[0];
                    const property = first?.split('.').at(-1) || '';
                    this.activeTab = property.startsWith('pearl') || property === 'jewelryType' ? 'pearl' : 'base';
                    if (first) this.$nextTick(() => this.$refs.dataForm.scrollToField(first));
                    return false;
                });
                if (!valid || !this.isEditorCurrent(version)) {
                    return;
                }
                let payload;
                try {
                    payload = this.sanitizePayload();
                } catch (error) {
                    this.advanced = true;
                    this.activeTab = error.tab || 'pearl';
                    this.$message.error(error.message);
                    return;
                }
                const hasSpecs = payload.specs && payload.specs.length > 0;
                if (hasSpecs && (!payload.skuList || payload.skuList.length === 0)) {
                    this.$message.error('存在规格时必须生成SKU');
                    this.activeTab = 'sku';
                    return;
                }
                const {data} = await this.$http({
                    url: `/mall/goods/aggregate/${!payload.goods.id ? 'save' : 'update'}`,
                    method: 'post',
                    data: payload,
                });
                if (!this.isEditorCurrent(version)) {
                    return;
                }
                if (!data || data.code !== 0) {
                    throw new Error(data?.msg || '商品保存失败, 请重试');
                }
                this.$message({message: '操作成功', type: 'success', duration: 1500});
                this.visible = false;
                this.originalForm = JSON.stringify(this.form);
                await this.returnToList();
            } catch (error) {
                if (this.isEditorCurrent(version)) {
                    this.$message.error(error.message || '商品保存失败, 请重试');
                }
            } finally {
                if (version === this._editorVersion) {
                    this.saving = false;
                }
            }
        },
    },
};
</script>

<style scoped>
.product-editor :deep(.el-form-item__label) {font-weight:600;}
.product-editor-actions {
    display: flex;
    justify-content: space-between;
    margin-bottom:10px;
    align-items:center;
    gap:8px;
    flex-wrap:wrap;
}
.product-editor-actions > div {display:flex; gap:8px; flex-wrap:wrap;}
.product-editor-actions .el-button + .el-button {margin:0;}
.product-basics :deep(.el-form-item) {margin-bottom:16px;}
.product-identity :deep(.el-input-number) {width:100%;}
.product-fields :deep(.el-form-item__label) {margin-bottom:4px;}
.product-fields :deep(.el-alert) {padding:6px 10px;}
.product-media {padding:12px 14px 0; margin-bottom:12px; background:var(--el-fill-color-lighter); border-radius:8px;}
.product-identity,.product-media {min-width:0;}
.product-workspace {min-width:0; display:grid; gap:22px;}
.product-fields {min-width:0;}
.product-basics {display:grid; gap:16px; align-items:start;}
.product-media :deep(.el-form-item) {margin-bottom:12px;}
.product-preview-heading {display:flex; justify-content:space-between; gap:8px; align-items:center; margin:0 0 10px;}
.product-preview-heading span,.editor-help {font-size:13px; color:var(--el-text-color-secondary);}
@media (min-width:1041px) and (min-height:610px) {
    .product-editor,.product-fields,.product-preview-pane {display:flex; flex-direction:column; height:100%; min-height:0;}
    .product-editor-actions {flex:none;}
    .product-workspace {flex:1; min-height:0; grid-template-rows:minmax(0,1fr);}
    .product-fields :deep(.el-tabs) {display:flex; flex-direction:column; min-height:0; flex:1;}
    .product-fields :deep(.el-tabs__content) {flex:1; min-height:0; overflow:auto;}
    .product-preview-pane :deep(.phone-preview) {flex:1; min-height:0; height:auto;}
    .product-workspace.with-preview {grid-template-columns:minmax(0,1fr) minmax(280px,34%);}
    .product-fields :deep(.el-tabs__content) {scroll-padding-block:16px;}
}
@media (min-width:1180px) {
    .product-workspace.with-preview {grid-template-columns:minmax(0,1fr) minmax(312px, min(35%,382px)); align-items:start;}
    .product-preview-pane {min-width:0;}
}
.product-fields {container-type:inline-size;}
@container (min-width:800px) {
    .product-basics {grid-template-columns:minmax(0,1fr) minmax(280px,34%);}
}
@media (max-width:1040px), (max-height:609px) and (max-width:1179px) {
    .product-preview-pane {grid-row:1; width:min(100%,420px); margin:auto;}
}

.gallery-empty {
    display: grid;
    min-height: 132px;
    place-items: center;
    color: var(--studio-muted);
}
.gallery-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(185px, 1fr));
    gap: 14px;
    padding: 14px;
    border: 1px dashed var(--studio-edge);
    border-radius: 8px;
    background: #f8f9f7;
}
.gallery-empty {
    grid-column: 1 / -1;
}
.gallery-tile {
    padding: 8px;
    border: 1px solid var(--studio-edge);
    border-radius: 6px;
    background: white;
}
.gallery-thumbnail {
    min-height: 86px;
    position: relative;
    margin-bottom: 8px;
}
.gallery-thumbnail .el-tag {
    position: absolute;
    top: 6px;
    right: 6px;
}
.gallery-row-actions {
    margin-top: 8px;
}

.gallery-actions,
.gallery-row-actions {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
}

.gallery-actions {
    margin-bottom: 14px;
}

.gallery-row-actions .el-button {
    margin-left: 0;
}

.gallery-uploads {
    padding: 12px;
    list-style: none;
    border: 1px solid var(--studio-edge);
    border-radius: 6px;
}

.gallery-uploads li {
    display: grid;
    grid-template-columns: minmax(120px, 1fr) minmax(180px, 2fr) auto auto;
    align-items: center;
    gap: 12px;
    min-height: 34px;
    overflow-wrap: anywhere;
}

.product-video {
    width: 100%;
    max-width: 640px;
    max-height: 60vh;
    margin-top: 20px;
    background: #17231f;
}
.mb10 {
    margin-bottom: 10px;
}

.mt10 {
    margin-top: 10px;
}

.spec-value-row {
    display: flex;
    align-items: center;
    margin-bottom: 8px;
}

.spec-value-input {
    width: 180px;
    margin-right: 8px;
}

.spec-pic-input {
    width: 260px;
    margin-right: 8px;
}
</style>
