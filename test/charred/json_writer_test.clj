(ns charred.json-writer-test
  (:require [clojure.test :refer :all]
            [charred.api :as api]
            [clojure.string :as str])
  (:import (java.io ByteArrayOutputStream StringWriter)
           (java.util Random)
           (charred CharredException JSONWriter UnsyncBufferedWriter)))

(deftest json-writer-can-flush
  (let [*did-flush (atom false)
        oos        (proxy [ByteArrayOutputStream] []

                          (flush []
                       (reset! *did-flush true)))
        f (api/json-writer-fn nil)
        ^JSONWriter json-writer (f oos)]
    (.flush json-writer)
    (is (= true @*did-flush))))

(deftest double-writer-matches-jdk
  (let [rng (Random. 42)
        neighbors (fn [^double d] [(Math/nextDown d) d (Math/nextUp d)])
        values (->> (concat [0.0 -0.0 0.5 -0.125 Double/MIN_NORMAL Double/MAX_VALUE]
                            (map #(Double/longBitsToDouble %) (range 1 1024))
                            (mapcat #(neighbors (Math/scalb 1.0 (int %))) (range -1074 1024))
                            (mapcat #(neighbors (Double/parseDouble (str "1e" %))) (range -323 309))
                            (repeatedly 20000 #(Double/longBitsToDouble (.nextLong rng))))
                    (filter #(Double/isFinite %))
                    (into [] (mapcat (fn [d] [d (- d)]))))
        expected (str "[" (str/join "," (map #(Double/toString %) values)) "]")
        sink (StringWriter.)
        ;; Build the JSONWriter directly - api/write-json passes its output through
        ;; clojure.java.io/writer, which would wrap this small buffer in a BufferedWriter
        ;; and leave JSONWriter writing through its own default sized buffer.
        buffer (UnsyncBufferedWriter. sink 64)
        writer (JSONWriter. buffer true true true nil @#'api/default-obj-fn)]
    (is (identical? buffer (.-w writer)))
    (.writeObject writer values)
    (.flush writer)
    (is (= expected (.toString sink)))))

(deftest double-writer-special-values
  (are [value] (thrown? CharredException (api/write-json-str value))
    Double/NaN Double/POSITIVE_INFINITY Double/NEGATIVE_INFINITY)
  (is (= "[0.1,0.3333333333333333,-0.0]"
         (api/write-json-str [(float 0.1) 1/3 -0.0]))))
