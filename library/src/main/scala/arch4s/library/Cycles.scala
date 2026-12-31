package arch4s.library

import scala.collection.mutable

/** Tarjan SCC + concrete-cycle extraction over a simple adjacency graph. */
private[library] object CycleFinder:
  def findCycles(graph: Map[String, Set[String]]): List[List[String]] =
    sccs(graph).filter(isCyclic(graph)).map(scc => extractCycle(scc, graph))

  /** As [[findCycles]], but nodes with the same `groupOf` belong together: only cycles through at least two groups are
    * reported.
    */
  def findCycles(graph: Map[String, Set[String]], groupOf: String => String): List[List[String]] =
    def spansGroups(nodes: Iterable[String]): Boolean = nodes.map(groupOf).toSet.size > 1
    sccs(graph).filter(spansGroups).map { scc =>
      val cycle = extractCycle(scc, graph)
      if spansGroups(cycle) then cycle else cycleAcrossGroups(scc, graph, groupOf)
    }

  /** A cycle through an edge that connects two groups; a strongly connected component spanning groups always has one.
    */
  private def cycleAcrossGroups(
      scc: Set[String],
      graph: Map[String, Set[String]],
      groupOf: String => String
  ): List[String] =
    def next(n: String): List[String] = graph.getOrElse(n, Set.empty).toList.filter(scc.contains).sorted
    val (from, to) = scc.toList.sorted.iterator
      .flatMap(a => next(a).iterator.filter(b => groupOf(a) != groupOf(b)).map(a -> _))
      .next()
    // breadth-first search for the way back, `to` -> ... -> `from`
    val previous = mutable.Map[String, String]()
    val queue = mutable.Queue(to)
    while !previous.contains(from) do
      val n = queue.dequeue()
      next(n).filter(m => m != to && !previous.contains(m)).foreach { m =>
        previous(m) = n
        queue.enqueue(m)
      }
    from :: Iterator.iterate(from)(previous).takeWhile(_ != to).toList.appended(to).reverse

  private def isCyclic(graph: Map[String, Set[String]])(scc: Set[String]): Boolean =
    scc.size > 1 || scc.exists(n => graph.getOrElse(n, Set.empty).contains(n))

  private def sccs(graph: Map[String, Set[String]]): List[Set[String]] =
    var counter = 0
    val index = mutable.Map[String, Int]()
    val low = mutable.Map[String, Int]()
    val onStack = mutable.Set[String]()
    val stack = mutable.Stack[String]()
    val result = mutable.ListBuffer[Set[String]]()

    def strongConnect(v: String): Unit =
      index(v) = counter
      low(v) = counter
      counter += 1
      stack.push(v)
      onStack += v
      graph.getOrElse(v, Set.empty).foreach { w =>
        if !index.contains(w) then
          strongConnect(w)
          low(v) = math.min(low(v), low(w))
        else if onStack.contains(w) then low(v) = math.min(low(v), index(w))
      }
      if low(v) == index(v) then
        val scc = mutable.Set[String]()
        var w = stack.pop()
        onStack -= w
        scc += w
        while w != v do
          w = stack.pop()
          onStack -= w
          scc += w
        result += scc.toSet

    graph.keys.foreach(v => if !index.contains(v) then strongConnect(v))
    result.toList

  /** Extracts one concrete cycle inside a strongly connected component. */
  private def extractCycle(scc: Set[String], graph: Map[String, Set[String]]): List[String] =
    val start = scc.head
    val path = mutable.ListBuffer[String](start)
    val onPath = mutable.Set[String](start)
    var cycle: List[String] = Nil

    def dfs(node: String): Unit =
      if cycle.isEmpty then
        graph.getOrElse(node, Set.empty).toList.sorted.filter(scc.contains).foreach { n =>
          if cycle.isEmpty then
            if onPath.contains(n) then cycle = path.drop(path.indexOf(n)).toList :+ n
            else
              path += n
              onPath += n
              dfs(n)
              path.remove(path.length - 1)
              onPath -= n
        }

    dfs(start)
    if cycle.isEmpty then List(start, start) else cycle
end CycleFinder
