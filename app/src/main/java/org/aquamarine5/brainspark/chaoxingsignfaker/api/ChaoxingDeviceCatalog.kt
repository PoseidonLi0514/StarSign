/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.api

import java.util.Locale

/**
 * 虚拟设备机型目录、品牌规格表与 WebView Chrome 版本表（纯静态数据表，原样迁自 ChaoxingDeviceInfoHelper）。
 */
internal object ChaoxingDeviceCatalog {
    internal val WEBVIEW_CHROME_VERSIONS = listOf(
        "114.0.5735.196",
        "116.0.5845.163",
        "118.0.5993.111",
        "119.0.6045.193",
        "120.0.6099.230",
        "122.0.6261.119",
        "124.0.6367.179",
        "126.0.6478.186",
        "128.0.6613.127",
        "130.0.6723.107",
        "131.0.6778.200",
        "132.0.6834.163",
        "133.0.6943.137",
        "134.0.6998.135"
    )

    internal data class BrandProfileSpec(
        val brand: String,
        val boards: List<Pair<String, String>>,
        val osBuilds: List<Pair<String, String>>,
        val displays: List<Pair<String, String>>,
        val fingerprintBuilder: (model: String, osVer: String, buildId: String, patch: Int) -> String,
    )

    private val vivo = listOf(
        "V2241A",
        "V2241HA",
        "V2242A",
        "V2227A",
        "V2309A",
        "V2324A",
        "V2359A",
        "V2324HA",
        "V2366GA",
        "V2415A",
        "V2405A",
        "V2419A",
        "V2458A",
        "V2454A",
        "V2509A",
        "V2609A",
        "V2244A",
        "V2283A",
        "V2323A",
        "V2364A",
        "V2429A",
        "V2430A",
        "V2465A",
        "V2571A",
        "V2140A",
        "V2168A",
        "V2180A",
        "V2236A",
        "V2317A",
        "V2559A",
        "V2559BA",
        "V2278A",
        "V2271A",
        "V2279A",
        "V2313A",
        "V2354A",
        "V2343A",
        "V2361GA",
        "V2410A",
        "V2456A",
        "V2506A",
        "V2516A",
        "V2607A",
        "V2561A",
        "V2553A",
        "V2344A",
    )

    private val iqoo = listOf(
        "V2171A",
        "V2217A",
        "V2243A",
        "V2304A",
        "V2307A",
        "V2408A",
        "V2505A",
        "V2546A",
        "V2564A",
        "V2606A",
        "V2231A",
        "V2301A",
        "V2338A",
        "V2403A",
        "V2425A",
        "V2463A",
        "V2520A",
        "V2573A",
        "V2618A",
        "V2270A",
        "V2314A",
        "V2361A",
        "V2417A",
        "V2452A",
        "V2507A",
        "V2536A",
        "V2551A",
        "V2603A",
        "V2329A",
    )

    private val huawei = listOf(
        "CET-AL00",
        "CET-AL60",
        "DCO-AL00",
        "BRA-AL00",
        "ALN-AL00",
        "ALN-AL10",
        "CLS-AL00",
        "PLR-AL00",
        "PLA-AL10",
        "LNA-AL00",
        "MNA-AL00",
        "ADY-AL00",
        "HBN-AL00",
        "HBN-AL10",
        "HBP-AL00",
        "NCO-AL00",
        "GLA-AL00",
        "FOA-AL00",
        "GOA-AL80",
        "GOA-AL80U",
        "BLK-AL00",
        "ADA-AL00",
        "ADA-AL00U",
        "BLK-AL80",
        "MIS-AL00",
    )

    private val honor = listOf(
        "LGE-AN00",
        "LGE-AN10",
        "PGT-AN00",
        "PGT-AN10",
        "BVL-AN00",
        "BVL-AN16",
        "PTP-AN00",
        "PTP-AN10",
        "BKQ-AN00",
        "BKQ-AN10",
        "LDY-AN00",
        "MLY-AN00",
        "WKL-AN20",
        "FNE-AN00",
        "SDY-AN00",
        "HPB-TN00",
        "ANP-AN00",
        "AGT-AN00",
        "REA-AN00",
        "REP-AN00",
        "MAG-AN00",
        "MAA-AN00",
        "MAA-AN10",
        "ELI-AN00",
        "AMM-AN00",
        "DNN-AN00",
        "DNP-AN00",
        "MEY-AN00",
        "VKJ-AN00",
        "FAA-AN00",
        "FAS-AN00",
        "FAP-AN00",
        "PPG-AN00",
        "ADT-AN00",
        "ALI-AN00",
        "ALP-AN00",
        "BRC-AN00",
        "BRP-AN00",
        "AGI-AN00",
        "MTN-AN00",
        "BSN-AN00",
    )

    private val oppo = listOf(
        "PFEM10",
        "PGEM10",
        "PHZ110",
        "PHY110",
        "PKB110",
        "PKC110",
        "PKT110",
        "PLB110",
        "PKJ110",
        "PLJ110",
        "PLG110",
        "PME110",
        "PMA110",
        "PMW110",
        "PMX110",
        "PGBM10",
        "PHW110",
        "PJJ110",
        "PJV110",
        "PKM110",
        "PLA110",
        "PYK110",
        "PADM00",
        "PBAM00",
        "PESM10",
        "PFTM20",
        "PHJ110",
        "PFUM10",
        "PHA120",
        "PFTM10",
        "PJB110",
        "PJG110",
        "PKA110",
        "PJY110",
        "PKQ110",
        "PKP110",
        "PLS120",
        "PLL110",
        "PLN110",
        "PLT120",
        "PMT110",
        "PYE110",
        "PYC110",
        "PGJM10",
        "PGIM10",
        "PJC110",
        "PJR110",
        "PKS110",
        "PLD110",
        "PLM110",
        "PLE110",
        "PYD110",
        "PMH110",
        "PMG110",
        "PYE130",
        "PGFM10",
        "PJH110",
        "PJW110",
    )

    private val samsung = listOf(
        "SM-S9110",
        "SM-S7110",
        "SM-S9210",
        "SM-S9310",
        "SM-S9420",
        "SM-A5360",
        "SM-A5460",
        "SM-A5560",
        "SM-A5660",
        "SM-S9180",
        "SM-S9280",
        "SM-S9380",
    )

    private val xiaomi = listOf(
        "2206123SC",
        "2211133C",
        "2210132C",
        "2304FPN6DC",
        "23127PN0CC",
        "23116PN5BC",
        "2311BPN23C",
        "24031PN0DC",
        "24129PN74C",
        "2410DPN6CC",
        "25019PNF3C",
        "25042PN24C",
        "25113PN0EC",
        "25098PN5AC",
        "2509FPN0BC",
        "2512BPNDAC",
        "25128PNA1C",
        "2605EPN8EC",
        "M531DA",
        "M025EC",
        "M610BB",
        "M154FF",
        "2109119BC",
        "2209129SC",
        "23046PNC9C",
        "24053PY09C",
        "25067PYE3C",
    )

    private val redmi = listOf(
        "23077RABDC",
        "2602BRNA4C",
        "22041219C",
        "22101317C",
        "22101316C",
        "22101316UCP",
        "23054RA19C",
        "23049RAD8C",
        "2312DRAABC",
        "2312DRA50C",
        "2312CRAD3C",
        "23090RA98C",
        "24094RAD4C",
        "24090RA29C",
        "24115RA8EC",
        "25098RA98C",
        "25080RABDC",
        "2510ERA8BC",
        "25104RADAC",
        "26021RN18C",
        "2607DRA18C",
        "24069RA21C",
        "24129RT7CC",
        "25053RT47C",
        "2511FRT34C",
        "2602BRT18C",
        "22011211C",
        "21121210C",
        "22081212C",
        "23013RK75C",
        "22127RK46C",
        "22122RK93C",
        "23078RKD5C",
        "23113RKC6C",
        "23117RK66C",
        "2311DRK48C",
        "2407FRK8EC",
        "24117RK2CC",
        "24122RKC7C",
        "25060RK16C",
        "2510DRK44C",
        "25102RKBEC",
        "25102RK69C",
        "2604FRK1EC",
        "M332BF",
        "M786BC",
        "M511CD",
        "M098FE",
    )

    private val oneplus = listOf(
        "NE2210",
        "PGKM10",
        "PGZ110",
        "PGP110",
        "PHB110",
        "PHK110",
        "PHP110",
        "PJA110",
        "PJD110",
        "PJE110",
        "PJF110",
        "PJX110",
        "PJZ110",
        "PKG110",
        "PKR110",
        "PKX110",
        "PLC110",
        "PLF110",
        "PLK110",
        "PLQ110",
        "PLR110",
        "PLZ110",
        "PMB110",
        "PLU110",
        "PLY110",
        "PYS110",
        "PYR110",
        "PYB110",
        "PYF110",
        "PMS110",
    )

    private val vivoSet = vivo.toSet()
    private val iqooSet = iqoo.toSet()
    private val huaweiSet = huawei.toSet()
    private val honorSet = honor.toSet()
    private val oppoSet = oppo.toSet()
    private val samsungSet = samsung.toSet()
    private val xiaomiSet = xiaomi.toSet()
    private val redmiSet = redmi.toSet()
    private val oneplusSet = oneplus.toSet()

    private val vivoSpec = BrandProfileSpec(
        brand = "vivo",
        boards = listOf(
            "k6989v1_64" to "mt6989",
            "kalama" to "qcom",
            "pineapple" to "qcom",
            "k6991v1_64" to "mt6991"
        ),
        osBuilds = listOf(
            "14" to "UP1A.231005.007",
            "15" to "AP3A.240905.015.A2",
            "14" to "UKQ1.230924.001",
            "13" to "TP1A.220624.014"
        ),
        displays = listOf(
            "1260*2800" to "3.0",
            "1080*2400" to "2.75",
            "1260*2800" to "2.8125"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            "vivo/$model/$model:$osVer/$buildId/compiler$patch:user/release-keys"
        }
    )

    private val iqooSpec = BrandProfileSpec(
        brand = "iQOO",
        boards = listOf(
            "kalama" to "qcom",
            "pineapple" to "qcom",
            "sun" to "qcom",
            "k6989v1_64" to "mt6989"
        ),
        osBuilds = listOf(
            "14" to "UP1A.231005.007",
            "15" to "AP3A.240905.015.A2",
            "14" to "UKQ1.230924.001"
        ),
        displays = listOf(
            "1260*2800" to "3.0",
            "1440*3200" to "3.5",
            "1260*2800" to "2.8125"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            "iQOO/$model/$model:$osVer/$buildId/compiler$patch:user/release-keys"
        }
    )

    private val huaweiSpec = BrandProfileSpec(
        brand = "HUAWEI",
        boards = listOf(
            "kirin9000s" to "kirin9000s",
            "kirin9010" to "kirin9010",
            "taro" to "qcom",
            "lahaina" to "qcom"
        ),
        osBuilds = listOf(
            "12" to "HUAWEI{model}",
            "12" to "HUAWEI{prefix}"
        ),
        displays = listOf(
            "1260*2720" to "3.0",
            "1212*2616" to "3.0",
            "1224*2700" to "3.0",
            "1084*2412" to "2.75"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            "HUAWEI/$model/HW${model.substringBefore("-")}:$osVer/$buildId/104.0.0.${patch}C00:user/release-keys"
        }
    )

    private val honorSpec = BrandProfileSpec(
        brand = "HONOR",
        boards = listOf(
            "kalama" to "qcom",
            "pineapple" to "qcom",
            "sun" to "qcom",
            "taro" to "qcom"
        ),
        osBuilds = listOf(
            "14" to "HONOR{model}",
            "15" to "HONOR{model}",
            "14" to "UKQ1.230917.001",
            "13" to "HONOR{model}"
        ),
        displays = listOf(
            "1280*2800" to "3.0",
            "1264*2800" to "3.0",
            "1200*2664" to "3.0",
            "1080*2412" to "2.75"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            "HONOR/$model/HN${model.substringBefore("-")}:$osVer/$buildId/8.0.0.${patch}C00:user/release-keys"
        }
    )

    private val oppoSpec = BrandProfileSpec(
        brand = "OPPO",
        boards = listOf(
            "kalama" to "qcom",
            "pineapple" to "qcom",
            "mt6989" to "mt6989",
            "mt6991" to "mt6991"
        ),
        osBuilds = listOf(
            "14" to "UKQ1.230924.001",
            "14" to "UP1A.231005.007",
            "15" to "AP3A.240617.008",
            "13" to "TP1A.220905.001"
        ),
        displays = listOf(
            "1264*2780" to "3.0",
            "1440*3168" to "3.5",
            "1080*2412" to "2.75",
            "1256*2760" to "3.0"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            "OPPO/$model/OP${model.takeLast(4)}:$osVer/$buildId/S.18$patch:user/release-keys"
        }
    )

    private val oneplusSpec = BrandProfileSpec(
        brand = "OnePlus",
        boards = listOf(
            "kalama" to "qcom",
            "pineapple" to "qcom",
            "sun" to "qcom"
        ),
        osBuilds = listOf(
            "14" to "UKQ1.230924.001",
            "15" to "AP3A.240617.008",
            "14" to "UP1A.231005.007"
        ),
        displays = listOf(
            "1264*2780" to "3.0",
            "1440*3168" to "3.5",
            "1272*2772" to "3.0"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            "OnePlus/$model/OP${model.takeLast(4)}:$osVer/$buildId/S.19$patch:user/release-keys"
        }
    )

    private val samsungSpec = BrandProfileSpec(
        brand = "samsung",
        boards = listOf(
            "kalama" to "qcom",
            "pineapple" to "qcom",
            "sun" to "qcom",
            "s5e8845" to "s5e8845"
        ),
        osBuilds = listOf(
            "14" to "UP1A.231005.007",
            "15" to "AP3A.240905.015.A2",
            "13" to "TP1A.220624.014"
        ),
        displays = listOf(
            "1080*2340" to "2.8125",
            "1440*3120" to "3.5",
            "1080*2340" to "3.0"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            val lower = model.lowercase(Locale.US)
            "samsung/$lower/$lower:$osVer/$buildId/${model.replace("-", "")}ZCU$patch:user/release-keys"
        }
    )

    private val xiaomiSpec = BrandProfileSpec(
        brand = "Xiaomi",
        boards = listOf(
            "kalama" to "qcom",
            "pineapple" to "qcom",
            "sun" to "qcom",
            "taro" to "qcom",
            "mt6989" to "mt6989"
        ),
        osBuilds = listOf(
            "14" to "UKQ1.230804.001",
            "14" to "UKQ1.231003.002",
            "15" to "AQ3A.240627.003",
            "15" to "AQ3A.240912.001",
            "13" to "TKQ1.220905.001"
        ),
        displays = listOf(
            "1200*2670" to "3.0",
            "1440*3200" to "3.5",
            "1220*2712" to "3.0",
            "1080*2400" to "2.75"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            val lower = model.lowercase(Locale.US)
            "Xiaomi/$lower/$lower:$osVer/$buildId/OS2.0.$patch.0:user/release-keys"
        }
    )

    private val redmiSpec = BrandProfileSpec(
        brand = "Redmi",
        boards = listOf(
            "kalama" to "qcom",
            "pineapple" to "qcom",
            "mt6897" to "mt6897",
            "mt6985" to "mt6985",
            "garnet" to "qcom"
        ),
        osBuilds = listOf(
            "14" to "UKQ1.230804.001",
            "14" to "UP1A.231005.007",
            "15" to "AQ3A.240912.001",
            "13" to "TP1A.220624.014"
        ),
        displays = listOf(
            "1220*2712" to "3.0",
            "1440*3200" to "3.5",
            "1080*2400" to "2.75"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            val lower = model.lowercase(Locale.US)
            "Redmi/$lower/$lower:$osVer/$buildId/OS1.0.$patch.0:user/release-keys"
        }
    )

    private val fallbackSpec = BrandProfileSpec(
        brand = "Android",
        boards = listOf(
            "kalama" to "qcom",
            "pineapple" to "qcom"
        ),
        osBuilds = listOf(
            "14" to "UP1A.231005.007",
            "15" to "AP3A.240905.015.A2"
        ),
        displays = listOf(
            "1080*2400" to "2.75",
            "1220*2712" to "3.0"
        ),
        fingerprintBuilder = { model, osVer, buildId, patch ->
            "Android/$model/$model:$osVer/$buildId/$patch:user/release-keys"
        }
    )

    internal fun resolveBrandSpec(deviceModel: String): BrandProfileSpec =
        when {
            deviceModel in vivoSet -> vivoSpec
            deviceModel in iqooSet -> iqooSpec
            deviceModel in huaweiSet -> huaweiSpec
            deviceModel in honorSet -> honorSpec
            deviceModel in oppoSet -> oppoSpec
            deviceModel in samsungSet -> samsungSpec
            deviceModel in xiaomiSet -> xiaomiSpec
            deviceModel in redmiSet -> redmiSpec
            deviceModel in oneplusSet -> oneplusSpec
            deviceModel.startsWith("SM-", ignoreCase = true) -> samsungSpec
            deviceModel.startsWith("V2", ignoreCase = true) ||
                    deviceModel.startsWith("PD", ignoreCase = true) -> vivoSpec
            deviceModel.contains("-AN", ignoreCase = true) ||
                    deviceModel.contains("-TN", ignoreCase = true) -> honorSpec
            deviceModel.contains("-AL", ignoreCase = true) -> huaweiSpec
            deviceModel.startsWith("NE", ignoreCase = true) -> oneplusSpec
            deviceModel.startsWith("P", ignoreCase = true) && deviceModel.length == 6 -> oppoSpec
            deviceModel.startsWith("2", ignoreCase = true) && deviceModel.endsWith("C", ignoreCase = true) ->
                if (deviceModel.contains("R")) redmiSpec else xiaomiSpec
            deviceModel.startsWith("M", ignoreCase = true) -> xiaomiSpec
            else -> fallbackSpec
        }

    internal val deviceModels: List<String> =
        vivo + iqoo + huawei + honor + oppo + samsung + xiaomi + redmi + oneplus
}
