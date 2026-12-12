package com.huanchengfly.tieba.post.utils

import android.content.Context
import android.util.Log
import com.huanchengfly.tieba.post.api.TiebaApi
import com.huanchengfly.tieba.post.api.models.SignResultBean
import com.huanchengfly.tieba.post.api.retrofit.exception.getErrorCode
import com.huanchengfly.tieba.post.api.retrofit.exception.getErrorMessage
import com.huanchengfly.tieba.post.models.SignDataBean
import com.huanchengfly.tieba.post.models.database.Account
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.util.concurrent.CancellationException
import java.util.concurrent.ThreadLocalRandom

abstract class IOKSigner(
    context: Context
) {
    private val contextWeakReference: WeakReference<Context> = WeakReference(context)

    val context: Context
        get() = contextWeakReference.get()!!

    abstract suspend fun start(): Boolean

    fun signFlow(signDataBean: SignDataBean): Flow<SignResultBean> {
        return TiebaApi.getInstance()
            .signFlow(signDataBean.forumId, signDataBean.forumName, signDataBean.tbs)
    }
}

/*
class MultiAccountSigner(
        context: Context
) : IOKSigner(context) {
    private val accounts: MutableList<Account> = mutableListOf()

    override suspend fun start() {
        accounts.clear()
        accounts.addAll(AccountUtil.allAccounts)
    }

    interface ProgressListener {
        fun onStart(
                total: Int
        )

        fun onProgressStart(
                signDataBean: SignDataBean,
                current: Int,
                total: Int
        )

        fun onProgressFinish(
                signResultBean: SignResultBean,
                current: Int,
                total: Int
        )

        fun onFinish(
                success: Boolean,
                signedCount: Int,
                total: Int
        )

        fun onFailure(
                current: Int,
                total: Int,
                errorCode: Int,
                errorMsg: String
        )
    }
}
*/

class SingleAccountSigner(
    context: Context,
    private val account: Account
) : IOKSigner(context) {
    companion object {
        const val TAG = "SingleAccountSigner"

        /**
         * 普通模式下每批并发签到的吧数量。
         * 分批并发 + 批间小间隔：既显著缩短总耗时，又避免瞬时突发请求触发风控。
         */
        private const val SIGN_BATCH_SIZE = 5

        /**
         * 普通模式下每批之间的间隔（毫秒）
         */
        private const val SIGN_BATCH_DELAY_NORMAL = 500L
    }

    var lastFailure: Throwable? = null

    private var mProgressListener: ProgressListener? = null

    fun setProgressListener(listener: ProgressListener?): SingleAccountSigner {
        mProgressListener = listener
        return this
    }

    /**
     * 慢速模式下退化为逐个签到并保留长随机间隔（原有防限流行为）；
     * 普通模式按 [SIGN_BATCH_SIZE] 个一批并发签到，批间间隔 [SIGN_BATCH_DELAY_NORMAL] 毫秒。
     */
    private val signBatchSize: Int
        get() = if (context.appPreferences.oksignSlowMode) 1 else SIGN_BATCH_SIZE

    private val signBatchDelay: Long
        get() = if (context.appPreferences.oksignSlowMode) {
            ThreadLocalRandom.current().nextInt(3500, 8000).toLong()
        } else {
            SIGN_BATCH_DELAY_NORMAL
        }

    override suspend fun start(): Boolean {
        var allSuccess = false
        var successCount = 0
        var totalCount = 0
        var completedCount = 0
        lastFailure = null
        Log.i(TAG, "start")

        // 1. 账号信息：优先使用本地已缓存的 tbs，省去为签到额外发起的整条登录链路请求；
        //    仅当本地没有有效 tbs 时才联网刷新。
        var userName = account.name?.takeIf { it.isNotBlank() }
        var tbs = account.tbs?.takeIf { it.isNotBlank() }
        if (userName == null || tbs == null) {
            try {
                val freshed = AccountUtil.fetchAccountFlow(account).first()
                userName = freshed.name?.takeIf { it.isNotBlank() } ?: userName
                tbs = freshed.tbs?.takeIf { it.isNotBlank() } ?: tbs
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastFailure = e
            }
        }
        if (tbs.isNullOrBlank()) {
            lastFailure?.let { e ->
                withContext(Dispatchers.Main) {
                    mProgressListener?.onFailure(
                        null,
                        0,
                        0,
                        e.getErrorCode(),
                        e.getErrorMessage()
                    )
                }
            }
            withContext(Dispatchers.Main) {
                mProgressListener?.onFinish(false, 0, 0)
            }
            return false
        }
        val tbsValue = tbs.orEmpty()
        val userNameValue = userName.orEmpty()

        try {
            // 2. 并行获取 mSign 等级信息与关注吧列表
            val (getForumListBean, forumRecommendBean) = coroutineScope {
                val forumList = async { TiebaApi.getInstance().getForumListFlow().first() }
                val recommend = async { TiebaApi.getInstance().forumRecommendFlow().first() }
                forumList.await() to recommend.await()
            }

            val useMSign = context.appPreferences.oksignUseOfficialOksign
            val mSignLevel = getForumListBean.level.toInt()
            val mSignMax = getForumListBean.msignStepNum.toInt()
            val signData = forumRecommendBean.likeForum
                .filter { it.isSign != "1" }
                .mapIndexedTo(mutableListOf()) { index, it ->
                    SignDataBean(
                        it.forumName,
                        it.forumId,
                        userNameValue,
                        tbsValue,
                        it.levelId.toInt() >= mSignLevel && index < mSignMax
                    )
                }
            totalCount = signData.size
            withContext(Dispatchers.Main) {
                mProgressListener?.onStart(totalCount)
            }

            // 3. 官方 mSign 批量签到：一次请求覆盖一批符合条件的吧
            if (useMSign && signData.isNotEmpty()) {
                val mSignData = signData.filter { it.canUseMSign }
                if (mSignData.isNotEmpty()) {
                    val signedIds = try {
                        TiebaApi.getInstance()
                            .mSign(mSignData.joinToString(",") { it.forumId }, tbsValue)
                            .first()
                            .info
                            .filter { it.signed == "1" }
                            .mapTo(mutableSetOf()) { it.forumId }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptySet<String>()
                    }
                    signData.removeAll { it.canUseMSign && it.forumId in signedIds }
                }
            }
            successCount = totalCount - signData.size
            completedCount = successCount

            // 4. 剩余的吧分批并发单签；单个吧失败只记录该错误，不再中断整体签到
            signData.chunked(signBatchSize).forEachIndexed { index, batch ->
                if (index > 0) delay(signBatchDelay)
                // 主线程串行更新完成数和通知，进度不依赖请求的返回顺序。
                withContext(Dispatchers.Main) {
                    batch.forEach { forum ->
                        launch {
                            mProgressListener?.onProgressStart(forum, completedCount, totalCount)
                            val result = try {
                                withContext(Dispatchers.Default) { signFlow(forum).first() }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                lastFailure = e
                                completedCount++
                                mProgressListener?.onFailure(
                                    forum,
                                    completedCount,
                                    totalCount,
                                    e.getErrorCode(),
                                    e.getErrorMessage()
                                )
                                return@launch
                            }
                            successCount++
                            completedCount++
                            mProgressListener?.onProgressFinish(
                                forum, result, completedCount, totalCount
                            )
                        }
                    }
                }
            }
            allSuccess = successCount == totalCount
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastFailure = e
            withContext(Dispatchers.Main) {
                mProgressListener?.onFailure(
                    null,
                    completedCount,
                    totalCount,
                    e.getErrorCode(),
                    e.getErrorMessage()
                )
            }
        }
        withContext(Dispatchers.Main) {
            mProgressListener?.onFinish(allSuccess, successCount, totalCount)
        }
        return allSuccess
    }
}

interface ProgressListener {
    fun onStart(
        total: Int
    )

    fun onProgressStart(
        signDataBean: SignDataBean,
        current: Int,
        total: Int
    )

    fun onProgressFinish(
        signDataBean: SignDataBean,
        signResultBean: SignResultBean,
        current: Int,
        total: Int
    )

    fun onFinish(
        success: Boolean,
        signedCount: Int,
        total: Int
    )

    fun onFailure(
        signDataBean: SignDataBean?,
        current: Int,
        total: Int,
        errorCode: Int,
        errorMsg: String
    )
}
