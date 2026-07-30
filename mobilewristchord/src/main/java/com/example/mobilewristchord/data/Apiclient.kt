package com.example.mobilewristchord.data

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

interface WristChordApi {
    @GET("search")
    suspend fun search(@Query("q") query: String): SearchResponse

    @GET("tab/{id}")
    suspend fun getTab(@Path("id") id: Long): TabResponse
}

object ApiClient {
    // Same backend the watch talks to.
    private const val BASE_URL = "https://wristchord-7empvreo5a-ts.a.run.app/"

    val api: WristChordApi by lazy {
        val moshi = Moshi.Builder()
            .add(KotlinJsonAdapterFactory())
            .build()

        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(WristChordApi::class.java)
    }
}