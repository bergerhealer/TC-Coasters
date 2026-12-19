package com.bergerkiller.bukkit.coasters.tracks;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Helper class for finding the shortest path from a node to another selected node
 */
public class TrackNodeSearchPath {
    private static final double MAX_SEARCH_DISTANCE = 8000; // 50 chunks

    public final HashSet<TrackNode> path = new HashSet<TrackNode>();
    public final List<TrackConnection> pathConnections = new ArrayList<TrackConnection>();
    public TrackNode current = null;
    private double searchDistance = 0.0;
    private boolean foundSelection = false;
    private boolean foundEnd = false;

    public TrackNodeSearchPath(TrackNodeSearchPath base) {
        this.path.addAll(base.path);
        this.pathConnections.addAll(base.pathConnections);
        this.current = base.current;
        this.searchDistance = base.searchDistance;
        this.foundSelection = base.foundSelection;
        this.foundEnd = base.foundEnd;
    }

    public TrackNodeSearchPath(TrackNode startNode) {
        this.current = startNode;
        this.path.add(startNode);
    }

    public void next(TrackNode node, TrackConnection connection) {
        this.path.add(node);
        this.pathConnections.add(connection);
        this.searchDistance += node.getPosition().distance(this.current.getPosition());
        this.current = node;
    }

    /**
     * Searches for the shortest path from the start node to any of the selected track nodes
     * 
     * @param startNode
     * @param selected
     * @return shorted path, null if no path could be found
     */
    public static TrackNodeSearchPath findShortest(TrackNode startNode, Set<TrackNode> selected) {
        // Shortcut
        if (selected.contains(startNode)) {
            return new TrackNodeSearchPath(startNode);
        } else if (selected.isEmpty()) {
            return null;
        }

        // Recursion using a list of paths (to avoid stack overflow)
        // 'Tick' each list once to move forwards
        // Drop/disable lists when their cost exceeds that of a path with a found other node
        // This avoids iterating more nodes than absolutely required
        List<TrackNodeSearchPath> paths = new ArrayList<TrackNodeSearchPath>();
        Set<TrackNode> visited = new HashSet<>();
        paths.add(new TrackNodeSearchPath(startNode));
        TrackNodeSearchPath bestPath = null;
        boolean finished = false;
        while (!finished) {
            finished = true;
            for (int i = 0; i < paths.size(); i++) {
                TrackNodeSearchPath path = paths.get(i);
                if (path.foundEnd) {
                    continue;
                }

                // Stop working on branches exceeding the best cost we've already found
                if (bestPath != null && path.searchDistance >= bestPath.searchDistance) {
                    path.foundEnd = true;
                    continue;
                }

                // Abort the search if the path exceeds the maximum permitted distance
                if (path.searchDistance >= MAX_SEARCH_DISTANCE) {
                    path.foundEnd = true;
                    continue;
                }

                // Still got more to do - reset finished flag
                finished = false;

                // Find the next node in the path to look at
                TrackNode nextNode = null;
                TrackConnection nextConnection = null;
                for (TrackConnection connection : path.current.getConnections()) {
                    TrackNode neighbour =  connection.getOtherNode(path.current);
                    if (path.path.contains(neighbour) || !visited.add(neighbour)) {
                        continue; // already traversed / we got from there
                    }

                    // Continue from next node. But if this is a splice into multiple paths,
                    // add additional node paths for all of those.
                    if (nextNode == null) {
                        nextNode = neighbour;
                        nextConnection = connection;
                    } else {
                        // Create a new branch, cloning this one as a base
                        TrackNodeSearchPath branch = new TrackNodeSearchPath(path);
                        branch.next(neighbour, connection);
                        if (selected.contains(neighbour)) {
                            branch.foundEnd = branch.foundSelection = true;
                            if (bestPath == null || bestPath.searchDistance > branch.searchDistance) {
                                bestPath = branch;
                            }
                        }
                        paths.add(branch);
                    }
                }

                if (nextNode == null) {
                    path.foundEnd = true;
                } else {
                    path.next(nextNode, nextConnection);
                    if (selected.contains(nextNode)) {
                        path.foundEnd = path.foundSelection = true;
                        if (bestPath == null || bestPath.searchDistance > path.searchDistance) {
                            bestPath = path;
                        }
                    }
                }
            }
        }

        return bestPath;
    }
}
