package com.paoge.hearassist.selfcheck.semantic

import java.io.File

/**
 * v0.2.1 · U4 进程级真推理入口。
 *
 * 为什么要有这个东西：verify_v0.2.1.py 的 engine_fn_10rounds 不接受"读一份早就写好的
 * JSON 回放 10 次"——那样必然一致。这里提供一个能被 python subprocess 现场调起的
 * JVM 入口，每调一次就真算一次，跑几轮就是几次独立推理。
 *
 * 用法:
 *   java -cp <classes>:<kotlin-stdlib> com.paoge.hearassist.selfcheck.semantic.SemanticCliKt <input.tsv>
 *
 * 输入 TSV 每行: seg_id \t raw \t confidence \t ts_start_ms \t ts_end_ms
 * 输出 stdout:   blocks=b_001:fallback_card,b_002:compare_table
 *                pending=s_501,s_502
 *                unclear=s_503
 */
fun main(args: Array<String>) {
    // 自证用：本次 JVM 的启动时刻。上层收集后看时间戳是不是 80 个互不相同、单调递增的，
    // 以此证明"真的跑了 80 次"，而不是 1 次结果被复制 80 遍。
    val startedAt = System.currentTimeMillis()
    if (args.isEmpty()) {
        System.err.println("usage: SemanticCli <input.tsv>")
        kotlin.system.exitProcess(2)
    }
    val f = File(args[0])
    if (!f.exists()) {
        System.err.println("no such file: ${f.absolutePath}")
        kotlin.system.exitProcess(2)
    }

    val segs = f.readLines().filter { it.isNotBlank() }.map { line ->
        val c = line.split("\t")
        SemanticEngine.Seg(
            id = c.getOrElse(0) { "" },
            text = c.getOrElse(1) { "" },
            conf = c.getOrElse(2) { "0" }.toDoubleOrNull() ?: 0.0,
            startMs = c.getOrElse(3) { "0" }.toLongOrNull() ?: 0L,
            endMs = c.getOrElse(4) { "0" }.toLongOrNull() ?: 0L
        )
    }

    val out = SemanticEngine.run(segs)

    val blocks = out.blocks.mapIndexed { i, b ->
        "b_" + (i + 1).toString().padStart(3, '0') + ":" + b.figure
    }.joinToString(",")
    val pending = out.pending.flatMap { it.segs }.distinct().joinToString(",")
    val unclear = out.unclearPool.joinToString(",")

    println("blocks=$blocks")
    println("pending=$pending")
    println("unclear=$unclear")
    println("start=$startedAt")
}
